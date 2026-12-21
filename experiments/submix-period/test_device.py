"""Offline device checks. No real mounts, service restarts, or audio streams."""
import hashlib
import shutil
import struct
import subprocess
import tempfile
from pathlib import Path

here = Path(__file__).parent.resolve() / "module"
def run(directory, command, success=True):
    result = subprocess.run(["/system/bin/sh", "-c", command], cwd=directory, text=True, capture_output=True)
    assert (result.returncode==0)==success, (command,result.stdout,result.stderr)
    return result.stdout.strip()

with tempfile.TemporaryDirectory(dir="/data/local/tmp") as temp:
    d = Path(temp)
    for f in here.glob("*.sh"):
        shutil.copy(f, d/f.name)
    setup = "set -eu; . ./common.sh; . ./match.sh; "
    run(d,setup+'make_image; read_plan; verify "$image" "$changed"')
    target,orig,changed,hal,ms,offset=(d/'plan').read_text().split()
    original=Path(target).read_bytes()
    image=(d/'lib-submix.so').read_bytes()
    offset=int(offset)
    assert original[:offset]==image[:offset] and original[offset+2:]==image[offset+2:]
    assert struct.unpack_from('<I',image,offset)[0]==0x52800140
    assert hashlib.sha256(original).hexdigest()==orig and hashlib.sha256(image).hexdigest()==changed
    print("PASS live HAL lookup, verified private copy, getter",ms,"-> 10 ms")
    # Move just the exported getter symbol to a different spot in a temporary
    # ELF fixture. The fixture is never loaded or executed.
    sym=run(d,setup+'echo "$symbol"')
    namepos=original.index(sym.encode()+b'\0')
    shoff=struct.unpack_from('<Q',original,40)[0]
    count=struct.unpack_from('<H',original,60)[0]
    sections=[struct.unpack_from('<IIQQQQIIQQ',original,shoff+i*64) for i in range(count)]
    tab=next(x for x in sections if x[1]==11)
    sympos=next(i for i in range(tab[4],tab[4]+tab[5],24) if struct.unpack_from('<I',original,i)[0]+sections[tab[6]][4]==namepos)
    addr=struct.unpack_from('<Q',original,sympos+8)[0]
    filepos=offset-(4 if original[offset-4:offset]==bytes.fromhex("5f2403d5") else 0)
    for bt,period in [(False,16),(True,21),(True,53),(False,9),(True,75)]:
        data=bytearray(original)
        sample=(bytes.fromhex("5f2403d5") if bt else b'')+struct.pack('<II',0x52800000+period*32,0xd65f03c0)
        newpos=filepos+4
        data[newpos:newpos+len(sample)]=sample
        struct.pack_into('<QQ',data,sympos+8,addr+4,len(sample))
        (d/'fixture').write_bytes(data)
        # Keep the 12-byte variant before the following symbol.
        valid=12<=period<=60 and len(sample)<=8
        if len(sample)==12:
            struct.pack_into('<QQ',data,sympos+8,addr,len(sample))
            newpos=filepos
            data[newpos:newpos+len(sample)]=sample
            (d/'fixture').write_bytes(data)
            valid=12<=period<=60
        output=run(d,setup+'locate_getter fixture',valid)
        if valid: assert output==f"{newpos+(4 if bt else 0)} {period}"
    run(d,setup+'locate_getter lib-submix.so',False)
    (d/'fixture').write_bytes(original[:256])
    run(d,setup+'locate_getter fixture',False)
    print("PASS moved symbol, BTI and plain getters, different periods, bounds, malformed and previously adjusted images")

    # Fixture-only shell replaces every filesystem and service operation with mocks.
    for name in ["post-fs-data.sh","service.sh"]:
        code=(d/name).read_text().replace('/system/bin/pidof','fake_pidof').replace('/system/bin/getprop','fake_getprop')
        (d/name).write_text(code)
    (d/'common.sh').write_text("""
bb=fake_bb
image=fake_image
target=fake_target
original=old
changed=new
module_service=submix
hal_name=fake_hal
read_plan() { return 0; }
verify() { [ "$case_id" != changed_rom ]; }
owned() { [ -e mounted ]; }
fake_bb() {
    case "$1" in
    sync|sleep|chcon) return 0 ;;
    mount) touch mounted ;;
    umount) unlink mounted ;;
    stat) echo 912 ;;
    seq) echo '1 2 3 4 5 6';;
    awk) [ "$case_id" != missing ];;
    timeout) echo 100 ;;
    rm) [ "$2" = pending ] && unlink pending ;;
    *) exit 11 ;;
    esac
}
fake_getprop() { case "$1" in sys.boot_completed) [ "$case_id" = stall ] && echo 0 || echo 1;; *) echo firmware;; esac; }
fake_pidof() {
    [ -e mounted ] || return 1
    if [ "$1" = audioserver ]; then echo 101
    elif [ "$case_id" = crash ] && [ "$i" = 2 ]; then echo 102
    else echo 100; fi
}
""" + "rollback()" + (here/"common.sh").read_text().split("rollback()",1)[1])
    (d/'fingerprint').write_text("firmware\n")
    for case,status in dict(normal="hal_loaded",pending="previous_boot_incomplete",changed_rom="unsupported_firmware",crash="hal_restarted",missing="image_not_loaded",stall="audio_startup_timeout").items():
        for name in ("mounted","disable","pending","status"):
            (d/name).unlink(missing_ok=True)
        if case=="pending":(d/'pending').touch()
        run(d,f"export case_id={case}; /system/bin/sh ./post-fs-data.sh && /system/bin/sh ./service.sh",case=="normal")
        assert (d/'status').read_text().strip()==status,case
        assert (d/'mounted').exists()==(case=="normal") and (d/'disable').exists()==(case!="normal")
    print("PASS simulated boot, previous failure, changed ROM, HAL restart, unloaded image and boot timeout")
