"""Ensure that the offline module uses the tested AArch64 source."""
from pathlib import Path
import re, tempfile, subprocess, os
root=Path(__file__).resolve().parents[1]
src=(root/'native/hdr_mirror_bytes.h').read_text()
data=bytes.fromhex(''.join(re.findall(r'0x([0-9a-f]{2})',src.split('mirror_hdr[64]')[1].split('};')[0])))
assert len(data)==64
with tempfile.TemporaryDirectory() as tmp:
    tool=Path(os.environ['ANDROID_NDK_HOME'])/'toolchains/llvm/prebuilt/linux-x86_64/bin'
    obj=Path(tmp)/'profile.o'
    raw=obj.with_suffix('.bin')
    cc=tool/'aarch64-linux-android34-clang'
    subprocess.run([cc,'-c',root/'native/hdr_mirror.S','-o',obj],check=True)
    subprocess.run([tool/'llvm-objcopy','-O','binary','-j','.text',obj,raw],check=True)
    assert raw.read_bytes()==data
    subprocess.run([cc,'-c',root/'native/hdr_virtual.S','-o',obj],check=True)
    subprocess.run([tool/'llvm-objcopy','-O','binary','-j','.text',obj,raw],check=True)
    assert raw.read_bytes()==bytes.fromhex(''.join(re.findall(r'0x([0-9a-f]{2})',src.split('mirror_virtual[64]')[1])))
    subprocess.run([cc,'-O2',root/'tests/mirror_profile_test.c',root/'tests/mirror_profile_test.S','-o',Path(tmp)/'mirror-test'],check=True)
    print("PASS display classifier matches native/hdr_mirror.S")
