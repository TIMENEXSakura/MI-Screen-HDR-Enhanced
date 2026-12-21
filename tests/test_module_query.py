"""Exercise the on-device query script against isolated manager directories."""
import os, subprocess, tempfile, uuid, shutil
from pathlib import Path
root=Path(__file__).resolve().parents[1]
shell=shutil.which('sh')
nonce=str(uuid.uuid4())
with tempfile.TemporaryDirectory() as tmp:
    base=Path(tmp)
    script=(root/'assets/module-query.sh').read_text().replace('$(id -u)','0').replace('/data/adb',str(base)).replace('/system/bin/sh',shell)
    def run():
        result=subprocess.run([shell,'-c',script],env=dict(os.environ,nonce=nonce),text=True,capture_output=True,check=True)
        return [l.split('|',1)[1] for l in result.stdout.splitlines() if l.startswith(nonce+'|')]
    h='mi_screen_hdr_enhanced'
    a='mi_recorder_submix'
    live=base/'modules'/h
    placeholder=base/'modules'/a
    staged=base/'modules_update'/a
    for path in (live,placeholder,staged):path.mkdir(parents=True)
    assert run()==[h+'|end',a+'|end']
    for d,id in ((live,h),(placeholder,a),(staged,a)):
        (d/'module.prop').write_text('id='+id+'\nversion=2.4\nversionCode=14\n')
    (placeholder/'update').touch()
    (live/'disable').touch()
    shutil.copy(root/'root-payload/module-info.sh',staged)
    result=run()
    assert result==[h+'|current|2.4|14|disabled|metadata',h+'|end',a+'|pending|2.4|14|reboot|reply',a+'|end'],result
    (staged/'module-info.sh').write_text('echo challenge=wrong\n')
    assert run()[2:]==[a+'|error',a+'|end']
    (staged/'module-info.sh').unlink()
    assert run()[2]==a+'|pending|2.4|14|reboot|metadata'
    (placeholder/'service.sh').touch()
    assert run()[2]==a+'|current|2.4|14|installed|metadata'
    print('PASS module handshake, pending-only placeholder, disabled state, wrong reply and legacy metadata')
