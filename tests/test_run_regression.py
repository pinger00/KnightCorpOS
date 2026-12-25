"""Regresión para run.py: salud, warmup, selección de modelo y limpieza."""
import os
import sys
from pathlib import Path
from unittest.mock import patch, MagicMock

import pytest

# Hacer importable run.py como módulo
ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

import run as run_mod
import requests


# ---------- check_service ----------

def test_check_service_rechaza_errores_en_json():
    """Un health con 'error' debe devolver False."""
    mock_resp = MagicMock()
    mock_resp.ok = True
    mock_resp.json.return_value = {"error": True, "status": "ok"}
    
    with patch.object(requests, 'get', return_value=mock_resp):
        assert run_mod.check_service("http://127.0.0.1:17494", require_loaded=True) is False


def test_check_service_accepta_status_ok():
    """Formato alternativo 'status': 'ok' sin campo 'ok' debe aceptarse."""
    mock_resp = MagicMock()
    mock_resp.ok = True
    mock_resp.json.return_value = {"status": "ok"}
    
    with patch.object(requests, 'get', return_value=mock_resp):
        assert run_mod.check_service("http://127.0.0.1:17494") is True


def test_check_service_requiere_loaded():
    """require_loaded=True debe fallar si 'loaded' no es True."""
    mock_resp = MagicMock()
    mock_resp.ok = True
    mock_resp.json.return_value = {"ok": True, "loaded": False}
    
    with patch.object(requests, 'get', return_value=mock_resp):
        assert run_mod.check_service("http://127.0.0.1:17494", require_loaded=True) is False


def test_check_service_rechaza_no_dict():
    """Si la respuesta no es un dict, debe devolver False."""
    mock_resp = MagicMock()
    mock_resp.ok = True
    mock_resp.json.return_value = ["not", "a", "dict"]
    
    with patch.object(requests, 'get', return_value=mock_resp):
        assert run_mod.check_service("http://127.0.0.1:17494") is False


# ---------- warm_service ----------

def test_warm_service_acepta_loaded_true():
    """warm_service debe devolver True cuando loaded=True y ok=True."""
    mock_resp = MagicMock()
    mock_resp.ok = True
    mock_resp.json.return_value = {"loaded": True, "ok": True}
    
    with patch.object(requests, 'post', return_value=mock_resp):
        assert run_mod.warm_service("http://127.0.0.1:17495") is True


def test_warm_service_rechaza_loaded_false():
    """warm_service debe devolver False cuando loaded=False."""
    mock_resp = MagicMock()
    mock_resp.ok = True
    mock_resp.json.return_value = {"loaded": False}
    
    with patch.object(requests, 'post', return_value=mock_resp):
        assert run_mod.warm_service("http://127.0.0.1:17495") is False


def test_warm_service_rechaza_ok_false():
    """warm_service debe devolver False cuando ok=False aunque loaded=True."""
    mock_resp = MagicMock()
    mock_resp.ok = True
    mock_resp.json.return_value = {"loaded": True, "ok": False}
    
    with patch.object(requests, 'post', return_value=mock_resp):
        assert run_mod.warm_service("http://127.0.0.1:17495") is False


# ---------- lmstudio_ready ----------

def test_lmstudio_ready_reconoce_modelo_configurado():
    """Debe reconocer un modelo 'loaded' con type 'llm' o 'vlm'."""
    mock_resp = MagicMock()
    mock_resp.raise_for_status.return_value = None
    mock_resp.ok = True
    mock_resp.json.return_value = {
        "data": [
            {"id": "qwen3.5-4b", "state": "loaded", "type": "llm"}
        ]
    }
    
    with patch.object(requests, 'get', return_value=mock_resp):
        os.environ["LMSTUDIO_MODEL"] = "qwen3.5-4b"
        assert run_mod.lmstudio_ready("http://127.0.0.1:1234") is True


def test_lmstudio_ready_rechaza_modelo_no_configurado():
    """Si LMSTUDIO_MODEL está configurado y no coincide, debe devolver False."""
    mock_resp = MagicMock()
    mock_resp.raise_for_status.return_value = None
    mock_resp.ok = True
    mock_resp.json.return_value = {
        "data": [
            {"id": "otro-modelo", "state": "loaded", "type": "llm"}
        ]
    }
    
    with patch.object(requests, 'get', return_value=mock_resp):
        os.environ["LMSTUDIO_MODEL"] = "qwen3.5-4b"
        assert run_mod.lmstudio_ready("http://127.0.0.1:1234") is False


def test_lmstudio_ready_sin_coincidencia():
    """Si ningún modelo está 'loaded', debe devolver False."""
    mock_resp = MagicMock()
    mock_resp.raise_for_status.return_value = None
    mock_resp.ok = True
    mock_resp.json.return_value = {"data": []}
    
    with patch.object(requests, 'get', return_value=mock_resp):
        assert run_mod.lmstudio_ready("http://127.0.0.1:1234") is False


# ---------- start_service_if_needed ----------

def test_start_service_reutiliza_si_ya_corre():
    """Si el servicio ya responde salud correcta, no debe crear proceso hijo."""
    with patch("run.check_service", return_value=True):
        result = run_mod.start_service_if_needed(
            "VoxCPM2", "http://127.0.0.1:17495",
            ["python", "-m", "fake"], str(ROOT)
        )
        # Debe devolver (None, False) — nada que arrancar
        assert result == (None, False)


def test_start_service_limpia_al_fallar():
    """Si el proceso hijo muere durante startup, debe limpiarse."""
    mock_child = MagicMock()
    mock_child.poll.return_value = 1  # terminó con error
    
    with patch("run.check_service", side_effect=[False, False, False]):
        with patch("run.subprocess.Popen", return_value=mock_child):
            with patch("run.ensure_available"):
                with patch("run.stop_children") as mock_stop:
                    result = run_mod.start_service_if_needed(
                        "FakeService", "http://127.0.0.1:18000",
                        ["python", "-m", "fake"], str(ROOT),
                        health_timeout=0.1
                    )
                    # Debe devolver (None, False) y haber llamado a stop_children
                    assert result == (None, False)
                    mock_stop.assert_called_once()
