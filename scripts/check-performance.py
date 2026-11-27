#!/usr/bin/env python3
"""Enforce the 100k/60 Hz dedicated-device performance targets from Macrobenchmark JSON."""
import argparse, json, math, pathlib, statistics
p=argparse.ArgumentParser()
p.add_argument('results',type=pathlib.Path)
p.add_argument('--fixture-size',type=int,required=True)
p.add_argument('--refresh-hz',type=int,required=True)
p.add_argument('--dedicated-device',action='store_true')
a=p.parse_args(); data=json.loads(a.results.read_text())
context=data['context']; device=context['build']['device']
if not a.dedicated_device or any(x in device.lower() for x in ('emu','generic','goldfish','ranchu')):
 print('Dedicated-device timing validation pending; emulator results are diagnostic only.'); raise SystemExit(0)
if a.fixture_size!=100000 or a.refresh_hz!=60: p.error('Acceptance requires the 100,000-episode fixture at 60 Hz')
bench={b['name']:b for b in data['benchmarks']}
def runs(name, metric):
 values=bench[name]['metrics'][metric]['runs']
 if len(values)<5: raise ValueError(f'{name}: at least five iterations required')
 return values
def percentile(values,q):
 values=sorted(values);i=(len(values)-1)*q;lo=math.floor(i);hi=math.ceil(i)
 return values[lo]+(values[hi]-values[lo])*(i-lo)
try:
 checks={
 'cold usable content':(statistics.median(runs('coldStartup','timeToFullDisplayMs')),2000),
 'warm usable content':(statistics.median(runs('warmStartup','timeToFullDisplayMs')),1000),
 'podcast first page p95':(percentile(runs('podcastFirstPage','podcastFirstPageFirstMs'),.95),300),
 'search first page p95 after debounce':(percentile(runs('searchFirstPage','searchFirstPageFirstMs'),.95),500),
 'scroll frame overrun p95':(bench['scrolling']['sampledMetrics']['frameOverrunMs']['P95'],0),
 'scroll frame overrun p99':(bench['scrolling']['sampledMetrics']['frameOverrunMs']['P99'],16.7)}
except (KeyError,ValueError) as error: p.error(f'Incomplete acceptance evidence: {error}')
for name,(actual,limit) in checks.items(): print(f'{name}: {actual:.2f} ms; limit {limit:.2f} ms; {"PASS" if actual<=limit else "FAIL"}')
raise SystemExit(int(any(actual>limit for actual,limit in checks.values())))
