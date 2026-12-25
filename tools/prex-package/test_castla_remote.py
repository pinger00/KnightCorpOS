"""Offline startup tests: every systemctl/Tailscale/elevation call is mocked."""
from contextlib import ExitStack, redirect_stdout
from copy import deepcopy
import fcntl
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import castla_remote as remote

HOST = 'portable.tail-example.ts.net:10000'
TS = '/usr/bin/tailscale'
STATUS = {'BackendState': 'Running', 'Self': {'DNSName': HOST.removesuffix(':10000') + '.',
                                           'CapMap': {'funnel': [], 'https': []}}}
PRIVATE = {'TCP': {'443': {'HTTPS': True}},
           'Web': {'portable.tail-example.ts.net:443': {'Handlers': {'/': {'Proxy': 'http://127.0.0.1:8443'}}}}}


def published(config):
    result = deepcopy(config)
    result.setdefault('TCP', {})['10000'] = {'HTTPS': True}
    result.setdefault('Web', {})[HOST] = {'Handlers': {'/': {'Proxy': remote.RELAY_URL}}}
    result.setdefault('AllowFunnel', {})[HOST] = True
    return result


def completed(code=0, stdout='', stderr=''):
    return subprocess.CompletedProcess([], code, stdout, stderr)


class ActivationTests(unittest.TestCase):
    def setUp(self):
        self.stack = ExitStack()
        self.addCleanup(self.stack.close)
        self.stack.enter_context(redirect_stdout(io.StringIO()))
        self.stack.enter_context(patch.object(remote, 'local_host', return_value=HOST))
        self.stack.enter_context(patch.object(remote, 'trusted_program', return_value=TS))
        self.reports = self.stack.enter_context(patch.object(remote, 'report'))
        self.elevation = self.stack.enter_context(patch.object(remote, 'elevation_command',
            return_value=['/usr/bin/pkexec', '--disable-internal-agent', TS, *remote.FUNNEL_ARGS]))
        self.runner = self.stack.enter_context(patch.object(remote, 'run', return_value=completed()))
        self.reader = self.stack.enter_context(patch.object(remote, 'read_json'))

    def simulate(self, configs, status=STATUS, effect=None):
        sequence = iter(configs)
        self.reader.side_effect = lambda *args: deepcopy(status if args[1:]==('status', '--json') else next(sequence))
        if effect is not None:
            self.runner.side_effect = effect
        remote.activate_funnel()
        return self.reports.call_args.args[0]

    def mutations(self):
        return [call.args for call in self.runner.call_args_list if 'funnel' in call.args]

    def test_active_is_idempotent_and_never_reprompts(self):
        self.assertEqual(self.simulate([published(PRIVATE)]), 'configured')
        self.assertEqual(self.mutations(), [])
        self.elevation.assert_not_called()
        self.runner.assert_any_call('systemctl', '--user', 'start', '--no-block', remote.UNIT)

    def test_operator_sets_only_fixed_port_and_preserves_443(self):
        self.assertEqual(self.simulate([PRIVATE, published(PRIVATE)]), 'configured')
        self.assertEqual(self.mutations(), [(TS, *remote.FUNNEL_ARGS)])
        self.assertEqual(remote.FUNNEL_ARGS, ('funnel', '--bg', '--yes', '--https=10000', 'http://127.0.0.1:19090'))
        self.elevation.assert_not_called()

    def test_permission_denial_uses_only_fixed_privileged_command(self):
        def effect(*args, **kwargs):
            if args == (TS, *remote.FUNNEL_ARGS):
                return completed(1, stderr='Access denied: operator permission required')
            return completed()
        self.assertEqual(self.simulate([PRIVATE, PRIVATE, published(PRIVATE)], effect=effect), 'configured')
        self.assertEqual(self.mutations(), [(TS, *remote.FUNNEL_ARGS),
            ('/usr/bin/pkexec', '--disable-internal-agent', TS, *remote.FUNNEL_ARGS)])
        self.assertIn('pending_permission', [call.args[0] for call in self.reports.call_args_list])

    def test_unknown_status_is_never_treated_as_empty_configuration(self):
        for config in [None, [], {'TCP': None}, {'Web': []}, {'AllowFunnel': False}]:
            with self.subTest(config=config):
                self.runner.reset_mock()
                self.assertEqual(self.simulate([config]), 'unverified')
                self.assertEqual(self.mutations(), [])
        self.elevation.assert_not_called()

    def test_conflicting_10000_service_or_extra_path_is_preserved(self):
        conflicts = [published(PRIVATE) for _ in range(4)]
        conflicts[0]['Web'][HOST]['Handlers']['/']['Proxy'] = 'http://127.0.0.1:8443'
        conflicts[1]['Web'][HOST]['Handlers']['/private'] = {'Path': '/private-files'}
        conflicts[2]['TCP']['10000'] = {'TCPForward': '127.0.0.1:8443'}
        conflicts[3]['Foreground'] = {'other-session': {'TCP': {'10000': {'HTTPS': True}}}}
        for config in conflicts:
            with self.subTest(config=config):
                self.runner.reset_mock()
                self.assertEqual(self.simulate([config]), 'conflict')
                self.assertEqual(self.mutations(), [])
        self.elevation.assert_not_called()

    def test_no_account_capability_does_not_prompt_for_local_privileges(self):
        status = deepcopy(STATUS)
        status['Self']['CapMap'].pop('funnel')
        self.assertEqual(self.simulate([PRIVATE], status), 'pending_account')
        self.assertEqual(self.mutations(), [])
        self.elevation.assert_not_called()

    def test_timeout_that_did_apply_is_verified_without_elevation(self):
        self.assertEqual(self.simulate([PRIVATE, published(PRIVATE)],
            effect=lambda *args, **kwargs: None if 'funnel' in args else completed()), 'configured')
        self.elevation.assert_not_called()

    def test_post_command_read_failure_does_not_elevate_blindly(self):
        self.assertEqual(self.simulate([PRIVATE, None], effect=lambda *args, **kwargs:
            completed(1, stderr='Access denied') if 'funnel' in args else completed()), 'unverified')
        self.elevation.assert_not_called()

    def test_detects_unexpected_change_to_443_without_reset_or_retry(self):
        changed = published(PRIVATE)
        changed['TCP']['443'] = {'TCPForward': '127.0.0.1:1234'}
        self.assertEqual(self.simulate([PRIVATE, changed]), 'unverified')
        self.assertEqual(len(self.mutations()), 1)
        self.elevation.assert_not_called()

    def test_cancelled_authorization_does_not_claim_public_access(self):
        self.assertEqual(self.simulate([PRIVATE, PRIVATE, PRIVATE], effect=lambda *args, **kwargs:
            completed(126, stderr='Access denied') if 'funnel' in args else completed()), 'failed')
        self.assertEqual(len(self.mutations()), 2)

    def test_missing_elevation_capability_returns_failed(self):
        self.elevation.return_value = None
        self.assertEqual(self.simulate([PRIVATE, PRIVATE], effect=lambda *args, **kwargs:
            completed(1, stderr='Access denied') if 'funnel' in args else completed()), 'failed')
        self.assertEqual(len(self.mutations()), 1)

    def test_configured_host_must_belong_to_this_pc(self):
        status = deepcopy(STATUS)
        status['Self']['DNSName'] = 'other.tail-example.ts.net.'
        self.assertEqual(self.simulate([], status), 'failed')
        self.runner.assert_not_called()

    def test_service_start_failure_never_publishes(self):
        self.assertEqual(self.simulate([], effect=lambda *args, **kwargs: completed(1)), 'failed')
        self.assertEqual(self.mutations(), [])


class LocalIntegrationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.stack = ExitStack()
        self.addCleanup(self.stack.close)
        self.stack.enter_context(patch.dict(os.environ, {'XDG_STATE_HOME': self.temp.name,
                                                        'XDG_CONFIG_HOME': self.temp.name}))
        self.stack.enter_context(redirect_stdout(io.StringIO()))

    def test_start_detaches_before_any_system_commands_or_permission_dialog(self):
        with patch.object(remote.subprocess, 'Popen') as spawn, patch.object(remote, 'run') as run:
            remote.main(['--start'])
        run.assert_not_called()
        spawn.assert_called_once()
        args, kwargs = spawn.call_args
        self.assertEqual(args[0][-1], '--worker')
        self.assertTrue(kwargs['start_new_session'])
        self.assertEqual(kwargs['stdin'], subprocess.DEVNULL)
        self.assertEqual(kwargs['stderr'], subprocess.STDOUT)
        self.assertEqual(Path(kwargs['stdout'].name) if isinstance(kwargs['stdout'].name, str)
                         else (remote.state_dir() / 'castla-remote.log'), remote.state_dir() / 'castla-remote.log')
        self.assertEqual((remote.state_dir() / 'castla-remote.log').stat().st_mode & 0o777, 0o600)

    def test_worker_lock_prevents_duplicate_authorization(self):
        with (remote.state_dir() / 'castla-remote.lock').open('w') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            with patch.object(remote, 'activate_funnel') as activate:
                remote.worker()
                activate.assert_not_called()

    def test_report_is_private_atomic_and_distinguishes_pending_from_active(self):
        remote.report('pending_permission', 'Waiting for local authorization', HOST)
        file = remote.state_dir() / 'castla-remote-status.json'
        self.assertEqual(json.loads(file.read_text())['state'], 'pending_permission')
        self.assertEqual(file.stat().st_mode & 0o777, 0o600)

    def test_host_comes_from_xdg_configuration_or_current_pc_never_machine_default(self):
        self.assertEqual(remote.local_host(STATUS), HOST)
        config = Path(self.temp.name) / 'prex/connection.json'
        config.parent.mkdir(exist_ok=True)
        config.write_text(json.dumps({'public_host': 'second.tail-other.ts.net:10000'}))
        self.assertEqual(remote.local_host(STATUS), 'second.tail-other.ts.net:10000')
        for invalid in ['pc..ts.net:10000', 'https://pc.tail.ts.net:10000', 'pc.tail.ts.net:443', 'pc.tail.ts.net:10000;id']:
            config.write_text(json.dumps({'public_host': invalid}))
            self.assertIsNone(remote.local_host(STATUS))

    def test_gui_elevation_is_not_a_shell_or_python_wrapper(self):
        with patch.dict(os.environ, {'DISPLAY': ':0'}), patch.object(remote, 'no_new_privileges', return_value=False), \
             patch.object(remote, 'trusted_program', side_effect=lambda name: '/usr/bin/' + name):
            self.assertEqual(remote.elevation_command(TS),
                ['/usr/bin/pkexec', '--disable-internal-agent', TS, *remote.FUNNEL_ARGS])

    def test_terminal_sudo_fallback_and_headless_noninteractive_mode(self):
        with patch.object(remote, 'no_new_privileges', return_value=False), \
             patch.object(remote, 'trusted_program', side_effect=lambda name: None if name == 'pkexec' else '/usr/bin/' + name):
            with patch.dict(os.environ, {'DISPLAY': ':0'}):
                self.assertEqual(remote.elevation_command(TS), ['/usr/bin/xterm', '-e', '/usr/bin/sudo', '--', TS, *remote.FUNNEL_ARGS])
            with patch.dict(os.environ, {'DISPLAY': '', 'WAYLAND_DISPLAY': ''}):
                self.assertEqual(remote.elevation_command(TS), ['/usr/bin/sudo', '-n', '--', TS, *remote.FUNNEL_ARGS])

    def test_no_new_privileges_never_attempts_elevation(self):
        with patch.object(remote, 'no_new_privileges', return_value=True), patch.object(remote, 'trusted_program') as trusted:
            self.assertIsNone(remote.elevation_command(TS))
            trusted.assert_not_called()

    def test_user_controlled_executable_is_not_elevated(self):
        file = Path(self.temp.name) / 'tailscale'
        file.write_text('#!/bin/sh\nexit 0\n')
        file.chmod(0o755)
        with patch.object(remote.shutil, 'which', return_value=str(file)):
            self.assertIsNone(remote.trusted_program('tailscale'))

    def test_relative_xdg_paths_are_not_used_as_bundle_paths(self):
        with patch.dict(os.environ, {'XDG_CONFIG_HOME': 'relative'}):
            self.assertEqual(remote.xdg_path('XDG_CONFIG_HOME', '.config'), Path.home() / '.config')


if __name__ == '__main__':
    unittest.main()
