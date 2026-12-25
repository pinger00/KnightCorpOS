import sys,unittest,tempfile,shutil
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parent.parent))
from action_candidate import verify_native_sources,NAP

class NativeSourceTests(unittest.TestCase):
    def test_modified_native_constant_is_rejected_before_conversion(self):
        pins=verify_native_sources()
        with tempfile.TemporaryDirectory() as name:
            base=Path(name)
            for rel in pins:
                dest=base/rel;dest.parent.mkdir(parents=True,exist_ok=True)
                shutil.copyfile(NAP/rel,dest)
            target=base/'common/realtime.py'
            target.write_bytes(target.read_bytes()+b'\nDT_MDL = 0.1\n')
            with self.assertRaisesRegex(ValueError,'common/realtime.py'):
                verify_native_sources(base)

if __name__=='__main__':unittest.main(verbosity=2)
