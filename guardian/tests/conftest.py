"""Guardian's tests run in demo mode, isolated from this machine: they assumed TESSIE_MOCK=true and no token in
the environment, and failed (502 / «no está conectado») wherever that was not so. Paths go to a temporary
folder so a test never reads or writes the real history or the stored credential."""
import os
import tempfile

_tmp = tempfile.mkdtemp(prefix="guardian-tests-")
os.environ.pop("TESSIE_TOKEN", None)
os.environ["TESSIE_MOCK"] = "true"
os.environ["TESSIE_DB_PATH"] = os.path.join(_tmp, "history.sqlite3")
os.environ["TESSIE_CREDENTIAL_PATH"] = os.path.join(_tmp, "token.dpapi")
os.environ["CONTROL_ENABLED"] = "false"
