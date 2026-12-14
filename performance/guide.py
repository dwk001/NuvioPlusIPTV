"""Measure isolated key-down to next presented frame on an idle guide."""
import json, sys, subprocess, time, re, statistics
from pathlib import Path

def shell(cmd):
    return subprocess.check_output(['adb','-s',sys.argv[1],'shell',cmd],text=True,timeout=120)

pkg='com.dwk001.performance_native'
sizes=json.loads(Path(sys.argv[2]).read_text())
params=' '.join('--ei '+key+' '+str(int(sizes[field])) for key,field in
                [('channels','channels'),('groups','groups'),('days','guide_days'),('programmes','programmes')])
shell(f'am start -W -S -n {pkg}/.GuideActivity {params}')
time.sleep(1)
pid=int(shell('pidof '+pkg))
layer=next(x for x in shell('dumpsys SurfaceFlinger --list').splitlines() if x.startswith(pkg+'/') and 'GuideActivity' in x)
keys=[22,22,21,21,20,19,123,19,20,122]*5
if 'GuideActivity' not in shell('dumpsys window | grep mCurrentFocus'): raise RuntimeError('Guide is not focused')
cmd='; '.join('input keyevent '+str(k)+'; sleep 0.20' for k in keys)
shell(cmd)
log=shell(f'logcat -d --pid={pid} -s Lab:I')
events=[tuple(map(int,m)) for m in re.findall(r'GRID key (\d+) (\d+) (\d+)',log)]
if len(events)!=len(keys): raise RuntimeError('Dropped keys')
last=sizes['channels']-1
expected=[(0,30),(0,60),(0,30),(0,0),(1,0),(0,0),(last,0),(last-1,0),(last,0),(0,0)]*5
if [e[1:] for e in events]!=expected: raise RuntimeError('Incorrect focus destination')
frames=shell("dumpsys SurfaceFlinger --latency '"+layer+"'").strip().splitlines()[1:]
presented=[int(x.split()[1])/1e6 for x in frames if 0<int(x.split()[1])<10**18]
latencies=[]
for i,(t,_,_) in enumerate(events):
    window=[p for p in presented if t<=p<(events[i+1][0] if i+1<len(events) else t+1000)]
    if len(window)!=1: raise RuntimeError('Ambiguous presentation interval')
    latencies.append(round(window[0]-t,2))
result=dict(index_ms=int(re.search(r'GRID ready (\d+)',log)[1]),median_ms=statistics.median(latencies),
            p95_ms=sorted(latencies)[47],max_ms=max(latencies),samples_ms=latencies)
print(result)
Path(sys.argv[3]).write_text(json.dumps(result,indent=2))
