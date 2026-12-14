"""Summarize complete runs, excluding one warm-up per implementation."""
import json, statistics, sys
from pathlib import Path

def summary(raw):
    engines=sorted(set(r['engine'] for r in raw['runs']))
    measured=[r for r in raw['runs'] if r['iteration']>0]
    rounds=max(r['iteration'] for r in measured)
    if rounds<5: raise ValueError("Need five measured rounds")
    out=['| Implementation | Launch ms | PSS MiB | Right | Down | Up | Left |',
         '|---|---:|---:|---:|---:|---:|---:|']
    for engine in engines:
        runs=[r for r in measured if r['engine']==engine]
        if sorted(r['iteration'] for r in runs)!=list(range(1,rounds+1)):
            raise ValueError('Incomplete comparison')
        stats=[engine,str(statistics.median(r['launch_ms'] for r in runs)),
               f"{statistics.median(r['pss_kib'] for r in runs)/1024:.1f}"]
        for d in ['right','down','up','left']:
            values=[next(j['p90_ms'] for j in r['journeys'] if j['direction']==d) for r in runs]
            stats.append(f"{statistics.median(values):.2f}")
        out.append('| '+' | '.join(stats)+' |')
    return '\n'.join(out)

if __name__=='__main__':
    print(summary(json.loads(Path(sys.argv[1]).read_text())))
