"""Exercise the on-device query script against isolated manager directories."""
import os, subprocess, tempfile, uuid, shutil
from pathlib import Path
root=Path(__file__).resolve().parents[1]
shell=shutil.which('sh')
nonce=str(uuid.uuid4())
with tempfile.TemporaryDirectory() as tmp:
    base=Path(tmp)
    script=(root/'assets/module-query.sh').read_text().replace('$(id -u)','0').replace('/data/adb',str(base)).replace('/system/bin/sh',shell)
    def run(script=script):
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

    # Simulate a running module independent of the Android services on the host.
    (placeholder/'update').unlink()
    shutil.rmtree(staged)
    shutil.copy(root/'root-payload/module-info.sh',placeholder)
    (placeholder/'status').write_text('hal_loaded\n')
    boot=Path('/proc/sys/kernel/random/boot_id').read_text().strip()
    marker=placeholder/'loaded'
    image=placeholder/'lib-submix.so'
    image.write_bytes(b'test image')
    stat=image.stat()
    device=f'{os.major(stat.st_dev):02x}:{os.minor(stat.st_dev):02x}'
    maps=base/'proc/53/maps'
    maps.parent.mkdir(parents=True)
    mapping=f'1000-2000 r-xp 00000000 {device} {stat.st_ino} /vendor/lib64/audio.so\n'
    maps.write_text(mapping)
    isolated=script.replace('/proc/$pid/maps',str(base)+'/proc/$pid/maps')
    def expect(state,hal='53',server='54'):
        commands=f"""
hal='{hal}'
dumpsys() {{ echo "$hal"; }}
pidof() {{ echo '{server}'; }}
sleep() {{ :; }}
"""
        result=run(commands+isolated)
        assert result[2:]==[a+'|current|2.4|14|'+state+'|reply',a+'|end'],result
    for hal,server in [(53,54),(53,12),(11,54),(11,12)]:
        marker.write_text(f'{boot} {hal} {server}\n')
        expect('hal_loaded')
    # The HAL becomes available between the first check and its only retry.
    recovering="""
dumpsys() { echo "$hal"; }
pidof() { echo 54; }
hal=''
sleep() { hal=53; }
"""
    assert run(recovering+isolated)[2]==a+'|current|2.4|14|hal_loaded|reply'
    expect('stale',hal='')
    expect('stale',server='')
    expect('stale',hal='11 53')
    marker.write_text(f'{uuid.uuid4()} 53 54\n')
    expect('stale')
    marker.unlink()
    expect('hal_loaded')  # Older modules did not write a boot marker.
    marker.write_text(f'{boot} 11 12\n')
    for invalid in [mapping.replace('r-xp','r--p'),mapping.replace(device,'ff:ff'),
                    mapping.replace(f' {stat.st_ino} ',f' {stat.st_ino+1} '),
                    mapping.rstrip()+' (deleted)\n','']:
        maps.write_text(invalid)
        expect('stale')
    maps.write_text(mapping)
    for flag,state in [('disable','disabled'),('remove','removing')]:
        (placeholder/flag).touch()
        expect(state)
        (placeholder/flag).unlink()
    image.unlink()
    expect('stale')
    print('PASS audio service restarts, loaded image, boot, missing service and disabled module checks')
