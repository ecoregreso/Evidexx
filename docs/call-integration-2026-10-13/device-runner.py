import argparse,json,subprocess,sys,time,re
from pathlib import Path
p=argparse.ArgumentParser();p.add_argument('--selection',required=True);p.add_argument('--log',required=True);p.add_argument('--expected',type=int,required=True);p.add_argument('--extra',action='append',default=[]);a=p.parse_args()
adb='/home/joe/1Deep/Android/Sdk/platform-tools/adb'
cmd=[adb,'-s','emulator-5586','shell','am','instrument','-w','-r','-e','class',a.selection]
for item in a.extra:
 key,value=item.split('=',1);cmd+=['-e',key,value]
cmd+=['com.aistudio.eviddex.rkqvwz.test/androidx.test.runner.AndroidJUnitRunner']
started=time.time()
with open(a.log,'w') as output:r=subprocess.run(cmd,stdout=output,stderr=subprocess.STDOUT)
raw=Path(a.log).read_text();match=re.search(r'OK \((\d+) tests?\)',raw)
okay=r.returncode==0 and bool(match) and int(match[1])==a.expected and 'FAILURES!!!' not in raw and 'shortMsg=' not in raw
result={'okay':okay,'expectedTests':a.expected,'passedTests':int(match[1]) if match else None,'commandExit':r.returncode,'durationSeconds':round(time.time()-started,3),'selection':a.selection,'extras':a.extra,'log':a.log}
Path(a.log+'.result.json').write_text(json.dumps(result,indent=2));print(json.dumps(result));sys.exit(0 if okay else 1)
