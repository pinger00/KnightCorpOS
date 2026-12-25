import json, sqlite3, time
from pathlib import Path
from typing import Any


class HistoryStore:
    def __init__(self, path: str):
        Path(path).parent.mkdir(parents=True, exist_ok=True)
        self.path = path
        with self.connect() as db:
            db.execute("CREATE TABLE IF NOT EXISTS snapshots (vin TEXT, captured_at INTEGER, source TEXT, payload TEXT, PRIMARY KEY(vin,captured_at,source))")
            db.execute("CREATE INDEX IF NOT EXISTS idx_snapshots ON snapshots(vin, captured_at)")
            db.execute("CREATE TABLE IF NOT EXISTS alert_resolutions (vin TEXT, code TEXT, resolved_at INTEGER, note TEXT, PRIMARY KEY(vin,code))")
            db.execute(
                "CREATE TABLE IF NOT EXISTS alert_events ("
                "vin TEXT, occurred_at INTEGER, code TEXT, payload TEXT, "
                "first_captured_at INTEGER, last_captured_at INTEGER, "
                "PRIMARY KEY(vin,occurred_at,code))"
            )
            db.execute("CREATE INDEX IF NOT EXISTS idx_alert_events ON alert_events(vin, occurred_at)")
            db.execute(
                "CREATE TABLE IF NOT EXISTS control_audit ("
                "id INTEGER PRIMARY KEY AUTOINCREMENT, vin TEXT, attempted_at INTEGER, "
                "action TEXT, params TEXT, interface TEXT, outcome TEXT, detail TEXT)"
            )
            db.execute("CREATE INDEX IF NOT EXISTS idx_control_audit ON control_audit(vin, attempted_at DESC)")

    def connect(self): return sqlite3.connect(self.path)

    def save(self, vin: str, source: str, payload: Any, captured_at: int | None = None):
        ts = captured_at or int(time.time())
        with self.connect() as db:
            db.execute("INSERT OR REPLACE INTO snapshots VALUES(?,?,?,?)", (vin, ts, source, json.dumps(payload)))

    def load(self, vin: str, source: str | None = None, since: int | None = None):
        query, args = "SELECT captured_at,source,payload FROM snapshots WHERE vin=?", [vin]
        if source: query += " AND source=?"; args.append(source)
        if since: query += " AND captured_at>=?"; args.append(since)
        query += " ORDER BY captured_at"
        with self.connect() as db:
            return [{"captured_at": r[0], "source": r[1], "payload": json.loads(r[2])} for r in db.execute(query, args)]

    def resolve_alert(self, vin: str, code: str, note: str = "", resolved_at: int | None = None):
        ts = resolved_at or int(time.time())
        with self.connect() as db:
            db.execute(
                "INSERT OR REPLACE INTO alert_resolutions(vin,code,resolved_at,note) VALUES(?,?,?,?)",
                (vin, code, ts, note[:500]),
            )
        return {"vin": vin, "code": code, "resolved_at": ts, "note": note[:500]}

    def reopen_alert(self, vin: str, code: str):
        with self.connect() as db:
            db.execute("DELETE FROM alert_resolutions WHERE vin=? AND code=?", (vin, code))

    def load_alert_resolutions(self, vin: str) -> dict[str, dict[str, Any]]:
        with self.connect() as db:
            rows = db.execute(
                "SELECT code,resolved_at,note FROM alert_resolutions WHERE vin=? ORDER BY resolved_at DESC",
                (vin,),
            )
        return {row[0]: {"resolved_at": row[1], "note": row[2]} for row in rows}

    @staticmethod
    def _alert_timestamp(value: Any) -> int | None:
        try:
            parsed = float(value)
        except (TypeError, ValueError):
            return None
        if parsed > 100_000_000_000:
            parsed /= 1000
        return int(parsed) if parsed > 0 else None

    def save_alert_events(self, vin: str, payload: Any, captured_at: int | None = None) -> int:
        """Persist dated firmware-alert events without duplicating repeated API reads."""
        rows = payload.get("results", []) if isinstance(payload, dict) else []
        captured = int(captured_at or time.time())
        saved = 0
        with self.connect() as db:
            for row in rows:
                if not isinstance(row, dict):
                    continue
                occurred_at = self._alert_timestamp(row.get("timestamp"))
                code = str(row.get("name") or row.get("code") or row.get("alert_name") or "").strip()
                if occurred_at is None or not code:
                    continue
                db.execute(
                    "INSERT INTO alert_events(vin,occurred_at,code,payload,first_captured_at,last_captured_at) "
                    "VALUES(?,?,?,?,?,?) "
                    "ON CONFLICT(vin,occurred_at,code) DO UPDATE SET "
                    "payload=excluded.payload,last_captured_at=excluded.last_captured_at",
                    (vin, occurred_at, code, json.dumps(row), captured, captured),
                )
                saved += 1
        return saved

    def load_alert_events(self, vin: str) -> dict[str, list[dict[str, Any]]]:
        with self.connect() as db:
            rows = db.execute(
                "SELECT payload FROM alert_events WHERE vin=? ORDER BY occurred_at",
                (vin,),
            )
            return {"results": [json.loads(row[0]) for row in rows]}

    @staticmethod
    def _safe_control_params(params: Any) -> dict[str, Any]:
        sensitive = {"pin", "password", "token", "value", "lat", "lon", "latitude", "longitude"}
        if not isinstance(params, dict):
            return {}
        return {
            str(key): "[oculto]" if str(key).lower() in sensitive else value
            for key, value in params.items()
        }

    def save_control_audit(
        self,
        vin: str,
        action: str,
        params: Any,
        interface: str,
        outcome: str,
        detail: str = "",
        attempted_at: int | None = None,
    ) -> int:
        timestamp = int(attempted_at or time.time())
        safe_params = self._safe_control_params(params)
        with self.connect() as db:
            cursor = db.execute(
                "INSERT INTO control_audit(vin,attempted_at,action,params,interface,outcome,detail) VALUES(?,?,?,?,?,?,?)",
                (vin, timestamp, action, json.dumps(safe_params), interface[:20], outcome[:30], detail[:500]),
            )
            return int(cursor.lastrowid)

    def load_control_audit(self, vin: str, limit: int = 50) -> list[dict[str, Any]]:
        with self.connect() as db:
            rows = db.execute(
                "SELECT id,attempted_at,action,params,interface,outcome,detail "
                "FROM control_audit WHERE vin=? ORDER BY attempted_at DESC,id DESC LIMIT ?",
                (vin, max(1, min(int(limit), 200))),
            )
            return [{
                "id": row[0], "attempted_at": row[1], "action": row[2],
                "params": json.loads(row[3]), "interface": row[4],
                "outcome": row[5], "detail": row[6],
            } for row in rows]
