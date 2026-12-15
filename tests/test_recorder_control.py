"""Exercise the wire protocol without changing the phone's render settings."""
from pathlib import Path
import os, shutil, subprocess, tempfile, uuid

source = Path(__file__).resolve().parents[1] / 'root-payload'
shell = '/system/bin/sh' if Path('/system/bin/sh').exists() else '/bin/sh'
with tempfile.TemporaryDirectory(dir=source.parent) as tmp:
    adb = Path(tmp)
    live, staged = (adb / base / 'mi_screen_hdr_enhanced' for base in ['modules', 'modules_update'])
    for folder in (live, staged):
        shutil.copytree(source, folder)
        (folder/'installation.id').write_text(str(uuid.uuid4())+'\n')
        (folder/'render-mode').write_text('default\n')
    mock = adb / 'mock'
    mock.mkdir()
    (mock/'id').write_text('#!'+shell+'\necho 0\n')
    (mock/'id').chmod(0o755)
    caps = adb/'caps'
    caps.write_bytes(b'debug.renderengine.backend\0SkiaVkRenderEngine\0')
    env = dict(os.environ, HDR_ADB_ROOT=str(adb), HDR_TEST_LIBRARIES=str(caps),
               HDR_PROC_ROOT=str(adb/'proc'), PATH=str(mock)+':'+('/system/bin' if shell.startswith('/system/') else '/usr/bin:/bin'))
    def call(action, *args, error=None):
        nonce = str(uuid.uuid4())
        p = subprocess.run([shell, str(live/'control.sh'), action, nonce, *args],
                           text=True, env=env, capture_output=True)
        assert not p.stderr, p.stderr
        if error:
            assert p.returncode == 1 and p.stdout.strip() == 'error='+error, p
            return
        assert p.returncode == 0, p
        rows = p.stdout.splitlines()
        values = dict(row.split('=', 1) for row in rows)
        assert len(values) == len(rows) and values['challenge'] == nonce
        assert values['protocol'] == 'mi-screen-hdr-enhanced/2'
        return values
    def install_mode():
        return subprocess.check_output([shell,'-c','MODDIR=$1; . "$MODDIR/common.sh"; render_install_mode','test',str(staged)],env=env,text=True).strip()

    proc = adb/'proc/456'
    proc.mkdir(parents=True)
    (proc/'cmdline').write_bytes(b'com.miui.screenrecorder:service\0')
    assert call('report','idle','idle','456')['child'] == 'online'
    shutil.rmtree(proc)
    assert call('status')['child'] == 'offline'
    call('report','idle','idle','456',error='not_recorder')
    for backend in ('vulkan','gles','default','vulkan'):
        state = call('select', backend)
        assert state['child'] == 'offline' and state['selected'] == backend and state['result'] == 'queued'
        assert (staged/'render-mode').read_text().strip() == backend == install_mode()
    print('PASS exited recorder: clean status, report rejection and Vulkan selection')
    assert not (staged/'child-message').exists() and not (staged/'render-result').exists()
    (live/'render-pending').touch()
    assert install_mode() == 'default'
    call('select','default',error='boot_busy')
    (live/'render-pending').unlink()
    (staged/'communication.protocol').write_text('other\n')
    call('select','default',error='mode_save')
    assert (live/'render-mode').read_text().strip() == 'vulkan'
    assert (staged/'render-mode').read_text().strip() == 'vulkan'
    print('PASS live and staged settings, install inheritance, pending boot and incompatible update')
