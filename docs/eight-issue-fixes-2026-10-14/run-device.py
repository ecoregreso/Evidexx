import subprocess,sys,re
from pathlib import Path
report=Path(__file__).resolve().parent
adb='/home/joe/1Deep/Android/Sdk/platform-tools/adb';base=[adb,'-s','emulator-5580']
mode=sys.argv[1]
if mode in ['install-original','install-current']:
 folder=Path('/tmp/eviddex-eight-final/original-apks') if mode=='install-original' else Path('/tmp/eviddex-eight-final/build/app/outputs/apk')
 apks=[folder/'app-debug.apk',folder/'app-debug-androidTest.apk'] if mode=='install-original' else [folder/'debug/app-debug.apk',folder/'androidTest/debug/app-debug-androidTest.apk']
 for p in apks:
  r=subprocess.run(base+['install','-r',str(p)],capture_output=True,text=True,check=True);print(r.stdout.strip())
elif mode=='credentials':
 subprocess.run(base+['shell',"run-as com.aistudio.eviddex.rkqvwz sh -c 'umask 077; cat > files/cloud-test.json'"],input=Path('/tmp/eviddex-eight-final/cloud-test.json').read_bytes(),check=True)
 print('Provisioned private disposable cloud-test credentials')
else:
 tests=sys.argv[2];args=base+['shell','am','instrument','-r','-w','-e','productionVerification','true']
 if mode=='upgrade-seed':args+=['-e','seedUpgrade','true']
 r=subprocess.run(args+['-e','class',tests,'com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner'],capture_output=True,text=True)
 text=r.stdout+r.stderr;(report/(mode+'.txt')).write_text(text)
 codes=re.findall(r'INSTRUMENTATION_STATUS_CODE: (-?\d+)',text)
 if not codes or any(c not in ['1','0'] for c in codes) or 'FAILURES' in text or 'INSTRUMENTATION_FAILED' in text:
  print(text[-6500:]);sys.exit(1)
 print(mode,'RAW PASSES',codes.count('0'),'NO SKIPS');print(text[-600:])
