"""Recovery must not mutate services when the model inventory is unavailable.
Run with unittest to avoid loading the app, .env or its background services.
"""
import os
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import run


class RecoveryInventoryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        lms = Path(self.temp.name) / 'lms'
        lms.write_text('not executable; all subprocess calls are mocked')
        self.env = patch.dict(os.environ, {
            'PREX_LMSTUDIO_MANAGED': 'true', 'PREX_LMS_BIN': str(lms),
            'LMSTUDIO_MODEL': 'test/model', 'PREX_LMSTUDIO_CONTEXT': '8192',
            'PREX_LMSTUDIO_PARALLEL': '1',
        })
        self.env.start()
        self.addCleanup(self.env.stop)

    def exercise(self, response):
        with patch.object(run.subprocess, 'run', return_value=response) as command, \
             patch.object(run, 'orphan_llama_servers', return_value=[222]) as orphans, \
             patch.object(run.os, 'kill') as kill, patch.object(run.time, 'sleep'), \
             patch('builtins.print'):
            run.ensure_lmstudio_model()
            return command.call_args_list, orphans.call_count, kill.call_count

    def test_failed_inventory_does_not_clean_or_load(self):
        calls, scanned, killed = self.exercise(SimpleNamespace(returncode=1, stdout='[]', stderr='unavailable'))
        self.assertEqual(len(calls), 1)
        self.assertEqual((scanned, killed), (0, 0))

    def test_malformed_inventory_does_not_clean_or_load(self):
        for payload in ('', 'null', '{}', '[null]', '[1]', '[{}]', '["model"]', 'invalid-json'):
            with self.subTest(payload=payload):
                calls, scanned, killed = self.exercise(SimpleNamespace(returncode=0, stdout=payload, stderr=''))
                self.assertEqual(len(calls), 1)
                self.assertEqual((scanned, killed), (0, 0))

    def test_ready_model_is_left_untouched(self):
        payload='[{"identifier":"test/model","contextLength":8192,"parallel":1}]'
        calls, scanned, killed = self.exercise(SimpleNamespace(returncode=0, stdout=payload, stderr=''))
        self.assertEqual(len(calls), 1)
        self.assertEqual((scanned, killed), (0, 0))

    def test_empty_successful_inventory_keeps_recovery_available(self):
        calls, scanned, killed = self.exercise(SimpleNamespace(returncode=0, stdout='[]', stderr=''))
        self.assertEqual(len(calls), 2)
        self.assertIn('load', calls[1].args[0])
        self.assertEqual((scanned, killed), (1, 1))


if __name__ == '__main__':
    unittest.main()
