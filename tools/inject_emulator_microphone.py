"""Stream the attributed bilingual fixture into a dedicated Android emulator microphone.

Generate emulator_controller_pb2*.py from the SDK's emulator_controller.proto first.
Start this harness before the native test. Use -e microphoneInjection true for
VideoEvidenceTest, or --proof-directory live-verification with -e liveCloudCapture true
for LiveCloudCaptureTest.
This harness requires a loopback emulator gRPC endpoint; host microphone stays disabled.
"""
import argparse
from pathlib import Path
import subprocess
import sys
import time
import wave

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--serial', required=True)
parser.add_argument('--proof-directory', choices=['verification', 'live-verification'], default='verification')
parser.add_argument('--proto-dir', required=True)
parser.add_argument('--adb', default='adb')
parser.add_argument('--grpc', default='127.0.0.1:8584')
parser.add_argument('--token-file', type=Path, required=True, help='SDK discovery INI for this dedicated emulator')
parser.add_argument('--fixture', type=Path, default=Path(__file__).resolve().parents[1] / 'app/src/androidTest/assets/mixed-languages.wav')
args = parser.parse_args()
sys.path.insert(0, args.proto_dir)
import grpc
import emulator_controller_pb2 as p
import emulator_controller_pb2_grpc as g
from google.protobuf.empty_pb2 import Empty

root = f'/sdcard/Android/data/com.aistudio.eviddex.rkqvwz/files/{args.proof_directory}/'
started_at = int(time.time())
deadline = time.monotonic() + 600
while time.monotonic() < deadline:
    check = subprocess.run([args.adb, '-s', args.serial, 'shell', 'stat', '-c', '%Y', root + 'injection-ready.txt'], capture_output=True)
    if check.returncode == 0 and int(check.stdout.strip()) >= started_at:
        break
    time.sleep(1)
else:
    raise RuntimeError('Camera injection readiness timed out')

token = next(line.split('=', 1)[1].strip() for line in args.token_file.read_text().splitlines() if line.startswith('grpc.token='))
metadata = [('authorization', 'Bearer ' + token)]
stub = g.EmulatorControllerStub(grpc.insecure_channel(args.grpc))
stub.setMicrophoneState(p.MicrophoneState(realAudioEnabled=False), timeout=5, metadata=metadata)
with wave.open(str(args.fixture), 'rb') as recording:
    assert recording.getnchannels() == 1 and recording.getsampwidth() == 2
    rate = recording.getframerate()
    # Flow control follows guest consumption; real-time mode can overwrite queued speech.
    def packets():
        while True:
            audio = recording.readframes(rate // 50)
            if not audio:
                break
            yield p.AudioPacket(format=p.AudioFormat(samplingRate=rate, channels=p.AudioFormat.Mono, format=p.AudioFormat.AUD_FMT_S16, mode=p.AudioFormat.MODE_UNSPECIFIED), audio=audio)
    started = time.monotonic()
    stub.injectAudio(packets(), timeout=180, metadata=metadata)
    print(f'Injected human English-Spanish-English speech through emulator microphone in {time.monotonic() - started:.2f}s', flush=True)
subprocess.run([args.adb, '-s', args.serial, 'shell', 'touch', root + 'injection-done.txt'], check=True)
