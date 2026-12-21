"""Package scripts only. A vendor image is generated privately on installation."""
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED
import sys
base=Path(__file__).resolve().parent / "module"
with ZipFile(sys.argv[1],"w") as z:
    for name in ("module.prop","skip_mount","common.sh","match.sh","customize.sh","post-fs-data.sh","service.sh"):
        info=ZipInfo(name,(2026,12,21,0,0,0))
        info.create_system=3
        info.external_attr=(0o100755 if name.endswith('.sh') else 0o100644)<<16
        z.writestr(info,(base/name).read_bytes(),compress_type=ZIP_DEFLATED)
