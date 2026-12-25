import unittest
import argparse
from portable_install import phone_ip, public_host, unit_text


class PortableInstallTest(unittest.TestCase):
    def test_different_machine_and_spaced_paths(self):
        unit = unit_text('/opt/Node Tools/node', '/home/other/Apps PREX/relay.mjs', '100.90.1.2', 'other.tail-demo.ts.net')
        self.assertIn('"/home/other/Apps PREX/relay.mjs"', unit)
        self.assertIn('CASTLA_PUBLIC_HOST=other.tail-demo.ts.net:10000', unit)
        self.assertNotIn('mi-ordenador', unit)

    def test_no_private_prex_port_or_injected_directives(self):
        for host in ('other.tail-demo.ts.net:443', 'http://other.tail-demo.ts.net', 'other.tail-demo.ts.net\nExecStart=bad', 'evil.com'):
            with self.assertRaises(argparse.ArgumentTypeError):
                public_host(host)

    def test_only_phone_tailnet_address(self):
        for ip in ('127.0.0.1', '192.168.43.1', '100.128.0.1', '100.90.0.1\nBad=yes'):
            with self.assertRaises(argparse.ArgumentTypeError):
                phone_ip(ip)
        self.assertEqual('100.64.0.1', phone_ip('100.64.0.1'))


if __name__ == '__main__':
    unittest.main()
