"""Compare the four same-device ABBA capture runs (actual JNI Bitmap digest).
The fixture itself removes only the 24 wall-clock bits from burst UI digests.
"""
from pathlib import Path
import re
import statistics
import sys
root=Path(__file__).resolve().parent.parent
names=['old1','new1','new2','old2']
def parse(name):
    p=root/f'capture-android-abba-{name}.log'
    s=p.read_text(encoding='utf-8-sig')
    phases={label:(int(mask),hashes.split(', ')) for label,mask,hashes in re.findall(r'KrkrCaptureQA: (\w+) dirty=(\d+) sha256=\[([^\]]+)\]',s)}
    capture_masks={label:int(mask) for label,mask in re.findall(r'KrkrCaptureQA: (\w+) dirty=\d+ .*?"captureReusedMask":(\d+)',s)}
    t=re.search(r'UI_BURST frames=60 engineMs=\[([^\]]+)\] medianMs=(\d+)',s)
    if not t: raise AssertionError(f'missing burst: {name}')
    times=[int(x) for x in t.group(1).split(', ')]
    median=int(t.group(2))
    assert len(times)==3 and median==statistics.median(times)
    junit=(root/f'capture-android-abba-{name}-junit.log').read_text(encoding='utf-16')
    assert 'OK (1 test)' in junit,name
    return phases,capture_masks,times,median
runs={n:parse(n) for n in names}
reference=runs['old1'][0]
for n in names:
    assert runs[n][0]==reference, (n, [(k,v,runs[n][0].get(k)) for k,v in reference.items() if runs[n][0].get(k)!=v])
    print(f"PASS {n}: all {len(reference)} phases dirty masks and exact BG/CHAR/UI SHA256 match old1")
for phase,(mask,hashes) in reference.items():
    print(f"{phase} dirty={mask}, SHA256={','.join(hashes)}")
for n in ['new1','new2']:
    m=runs[n][1]
    for phase,expected in [('staticBase',7),('staticText',7),('uiOnly',3),('overscanOnly',5),('bgSameImageRect',6),('painterFallback',0)]:
        assert m[phase]==expected,(n,phase,m.get(phase),expected)
    print(f"PASS {n}: actual capture reuse masks static=7, UI-only=3, overscan-only=5, BG-only=6, fallback=0")
for n in names:
    print(f"{n}: 60-frame burst engine ms {runs[n][2]}; median {runs[n][3]}")
old=[t for n in ['old1','old2'] for t in runs[n][2]]
new=[t for n in ['new1','new2'] for t in runs[n][2]]
for v,a in [('before',old),('after',new)]:
    print(f"{v} pooled n={len(a)} median: {statistics.median(a):.1f} ms / 60 = {statistics.median(a)/60:.3f} ms per forced completion")
print(f"pooled median reduction = {100*(1-statistics.median(new)/statistics.median(old)):.1f}%")
