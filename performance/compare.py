"""Release TV lab. Run only on a dedicated, awake, authorized test device."""
import argparse, json, math, re, subprocess, time
from pathlib import Path

def shell(command):
    return subprocess.check_output(['adb','-s',args.serial,'shell',command],text=True,timeout=45).strip()

def percentile(values,p):
    return round(sorted(values)[math.ceil(len(values)*p)-1],2)

def run(engine, iteration):
    pkg='com.dwk001.performance_'+engine
    start=shell('am start -W -S -n '+pkg+'/.MainActivity')
    launch=int(re.search(r'TotalTime: (\d+)',start)[1])
    time.sleep(2)
    pid=shell('pidof '+pkg)
    if not pid.isdigit(): raise RuntimeError(start)
    layers=shell('dumpsys SurfaceFlinger --list').splitlines()
    names=[s for s in layers if s.startswith(('SurfaceView - '+pkg+'/',pkg+'/','SurfaceView['+pkg+'/'))]
    if not names: raise RuntimeError('Missing test layer')
    layer=next((s for s in names if s.startswith('SurfaceView')),names[0])
    def frames():
        data=shell("dumpsys SurfaceFlinger --latency '"+layer+"'").splitlines()
        return int(data[0]),[int(v.split()[1]) for v in data[1:] if 0<int(v.split()[1])<10**18]
    def foreground():
        if pkg not in shell("dumpsys window | grep mCurrentFocus"):
            raise RuntimeError("Unexpected foreground app. Stopping input.")
    results=[]
    for direction,code,target in [('right',22,12),('down',20,320),('up',19,12),('left',21,0)]:
        foreground()
        period,old=frames()
        if not old: raise RuntimeError("No frame history")
        count=12 if code>20 else 8
        shell('input keyevent '+' '.join([str(code)]*count)+'; sleep 0.45')
        foreground()
        _,new=frames()
        times=[t for t in new if t>old[-1]]
        if len(times)<3 or old[-1] not in new: raise RuntimeError('Missing or truncated frame history')
        # Input is sent in bursts; the settled hero also contributes to the observed intervals.
        gaps=[(b-a)/1e6 for a,b in zip(times,times[1:])]
        logs=shell('logcat -d --pid='+pid+' -t 250')
        ids=re.findall(r'LAB (\d+)',logs)
        if not ids or int(ids[-1])!=target: raise RuntimeError((direction,target,ids[-6:]))
        results.append(dict(direction=direction,intervals_ms=[round(g,3) for g in gaps],
            p90_ms=percentile(gaps,.90),frames=len(times),period_ms=period/1e6,
            over_budget=sum(g>1.5*period/1e6 for g in gaps),endpoint=target))
    memory=shell('dumpsys meminfo '+pkg)
    pss=re.search(r'TOTAL(?: PSS:)?\s+(\d+)',memory)
    shell('am force-stop '+pkg)
    return dict(engine=engine,iteration=iteration,launch_ms=launch,pss_kib=int(pss[1]) if pss else None,journeys=results)

if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('serial')
    p.add_argument('output',type=Path)
    p.add_argument('--engines', nargs='+', choices=['compose','native','flutter'], default=['compose','native','flutter'])
    p.add_argument('--iterations',type=int,default=5)
    args=p.parse_args()
    data=dict(model=shell('getprop ro.product.model'),sdk=shell('getprop ro.build.version.sdk'),runs=[])
    for i in range(args.iterations+1):
        offset=i%len(args.engines)
        for engine in args.engines[offset:]+args.engines[:offset]:
            r=run(engine,i)
            data['runs'].append(r)
            args.output.write_text(json.dumps(data,indent=2))
            print(i,engine,r['launch_ms'],r['pss_kib'],[j['p90_ms'] for j in r['journeys']],flush=True)
