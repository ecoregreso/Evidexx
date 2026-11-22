import json, subprocess
from pathlib import Path

adb = '/home/joe/1Deep/Android/Sdk/platform-tools/adb'
prefix = [adb, '-s', 'emulator-5586']
key = 'data_sync_fgs_timeout_duration'
def shell(*args):
    return subprocess.check_output(prefix + ['shell', *args], text=True).strip()
original = shell('device_config', 'get', 'activity_manager', key)
log = Path('/tmp/eviddex-wiring-platform-timeout-test.log')
result_path = Path('/tmp/eviddex-wiring-platform-timeout-configuration.json')
result = {'emulator': 'emulator-5586', 'original': original, 'testValueMs': 1000, 'restored': False, 'passed': False}
try:
    shell('device_config', 'put', 'activity_manager', key, '1000')
    assert shell('device_config', 'get', 'activity_manager', key) == '1000'
    with log.open('w') as output:
        run = subprocess.run(prefix + ['shell', 'am', 'instrument', '-w', '-r',
            '-e', 'foregroundTimeoutTest', 'true', '-e', 'class',
            'com.example.RecoveryPlatformTimeoutTest',
            'com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner'],
            stdout=output, stderr=subprocess.STDOUT, timeout=240)
    body = log.read_text()
    result['passed'] = run.returncode == 0 and 'OK (1 test)' in body and 'FAILURES!!!' not in body
    print(body[-3000:])
finally:
    if original == 'null':
        shell('device_config', 'delete', 'activity_manager', key)
    else:
        shell('device_config', 'put', 'activity_manager', key, original)
    result['restored'] = shell('device_config', 'get', 'activity_manager', key) == original
    result_path.write_text(json.dumps(result, indent=2)+'\n')
    print(json.dumps(result))
assert result['passed'] and result['restored'], 'Actual platform timeout verification failed; configuration was restored.'
