import subprocess
from pathlib import Path

adb = '/home/joe/1Deep/Android/Sdk/platform-tools/adb'
prefix = [adb, '-s', 'emulator-5586']
root = Path('/tmp/eviddex-r1-r2-build/outputs/apk')
for apk in [root/'debug/app-debug.apk', root/'androidTest/debug/app-debug-androidTest.apk']:
    subprocess.run(prefix + ['install', '-r', str(apk)], check=True)
classes = ','.join([
    'com.example.RecorderServiceTest',
    'com.example.VideoEvidenceTest#backgroundVideoStopReportsSealOrPendingRetryAndSealsExactlyOnce',
    'com.example.VideoEvidenceTest#mp4SpeechUsesProductionStopBudgetThenExplicitRetryAndVerifiesTwoSpeakers',
    'com.example.VideoEvidenceTest#onScreenVideoStopReportsSealOrPendingRetryWithAutomaticAudioAndDetectsTamper',
    'com.example.PendingRetryUiTest',
    'com.example.SpeechLanguagesTest',
    'com.example.LiveTranscriptScriptTest#firstFiveSecondSegmentProducesWordsWithoutStopOrMoreAudio',
    'com.example.PendingSpeechCloudTest',
    'com.example.LiveProgressiveCloudTest',
])
log = Path('/tmp/eviddex-wiring-clean-device-tests.log')
with log.open('w') as output:
    result = subprocess.run(prefix + ['shell', 'am', 'instrument', '-w', '-r', '-e', 'class', classes,
        'com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner'],
        stdout=output, stderr=subprocess.STDOUT, timeout=1500)
body = log.read_text()
print(body[-2000:])
assert result.returncode == 0 and 'OK (11 tests)' in body and 'FAILURES!!!' not in body, 'Device suite did not pass cleanly; retain the log.'
print('FINAL_DEVICE_SUITE_PASSED_11')
