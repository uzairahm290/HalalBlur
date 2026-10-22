import os, sys, json, numpy as np
exec(open(os.path.join(os.path.dirname(os.path.abspath(__file__)),'evalfull_head.py')).read())
FUSE=os.environ.get('FUSE','old')
def fuse_new(ps,fs):
    """Relaxed linking: face centre inside the body box grown by 10%; nearest body top wins."""
    owner=[None]*len(ps); left=[]
    for f in sorted(fs,key=lambda f:-(f[0][2]-f[0][0])*(f[0][3]-f[0][1])):
        fb=f[0]; fx,fy=(fb[0]+fb[2])/2,(fb[1]+fb[3])/2; fw=fb[2]-fb[0]; best=-1; bc=1e18
        for i,(p,s) in enumerate(ps):
            if owner[i] is not None: continue
            pw,ph=p[2]-p[0],p[3]-p[1]; g=0.1*pw
            if not(p[0]-g<=fx<=p[2]+g and p[1]-0.1*ph<=fy<=p[3]): continue
            if fw>pw*1.3: continue
            c=abs(fy-(p[1]+0.12*ph))/ph+abs(fx-(p[0]+p[2])/2)/pw   # face near the top centre of the body
            if c<bc: bc=c; best=i
        if best>=0: owner[best]=f
        else: left.append(f)
    out=[]
    for (p,s),f in zip(ps,owner):
        if f is None: out.append((p,s,None)); continue
        h=head(f[0]); out.append(([min(p[0],h[0]),min(p[1],h[1]),max(p[2],h[2]),max(p[3],h[3])],max(s,f[1]),f))
    out+=[(head(f[0]),f[1],f) for f in left]
    return out
def fuse_old(ps,fs):
    r=fuse(ps,fs)  # returns (box,score); recover face linkage by re-running the old rule
    owner=[None]*len(ps); left=[]
    for f in sorted(fs,key=lambda f:-(f[0][2]-f[0][0])*(f[0][3]-f[0][1])):
        fx,fy=(f[0][0]+f[0][2])/2,(f[0][1]+f[0][3])/2; best=-1; ba=1e18
        for i,(p,s) in enumerate(ps):
            if owner[i] is not None: continue
            if not(p[0]<=fx<=p[2] and p[1]<=fy<=p[3]): continue
            if fy>p[1]+(p[3]-p[1])*.6 or (f[0][2]-f[0][0])>(p[2]-p[0])*1.1: continue
            a=(p[2]-p[0])*(p[3]-p[1])
            if a<ba: ba=a; best=i
        if best>=0: owner[best]=f
        else: left.append(f)
    return [(b,s,o) for (b,s),o in zip(r,owner+left)]
def inter(a,b):
    iw=min(a[2],b[2])-max(a[0],b[0]); ih=min(a[3],b[3])-max(a[1],b[1])
    return iw*ih if iw>0 and ih>0 else 0
area=lambda b:max(0,b[2]-b[0])*max(0,b[3]-b[1])
def merge_contained(ps,t):
    ps=sorted(ps,key=lambda p:-area(p[0])); i=0
    while i<len(ps):
        j=i+1
        while j<len(ps):
            a,b=ps[i][0],ps[j][0]
            if inter(a,b)>=t*min(area(a),area(b)):
                ps[i]=([min(a[0],b[0]),min(a[1],b[1]),max(a[2],b[2]),max(a[3],b[3])],max(ps[i][1],ps[j][1])); ps.pop(j); j=i+1
            else: j+=1
        i+=1
    return ps
def absorb(subj,t):
    """A face-less subject mostly inside (or mostly covering) a face-linked one belongs to that person."""
    withf=[s for s in subj if s[2] is not None]; out=list(withf)
    for s in subj:
        if s[2] is not None: continue
        host=None; best=0
        for k,h in enumerate(out):
            if h[2] is None: continue
            ov=inter(s[0],h[0])/max(1e-6,min(area(s[0]),area(h[0])))
            if ov>=t and ov>best: best=ov; host=k
        if host is None: out.append(s)
        else:
            h=out[host]; a,b=h[0],s[0]
            out[host]=([min(a[0],b[0]),min(a[1],b[1]),max(a[2],b[2]),max(a[3],b[3])],max(h[1],s[1]),h[2])
    return out
CONFIGS=json.loads(os.environ['CONFIGS'])
R={c['name']:dict(missed=[],fp_neg=0,fp_pos=0,face_people=0,face_unlinked=0) for c in CONFIGS}; cache={}
def run(c,fr,key):
    k=key+(c['step'],c['model'],c['tiles'])
    if k not in cache: cache[k]=(persons(fr,c['model'],c['tiles']),faces(fr))
    ps,fs=cache[k]
    tb=c.get('tile_birth',c['birth'])
    ps=[p for p in ps if p[1]>=(tb if p[2] else c['birth'])]
    ps=merge_contained([(p[0],p[1]) for p in ps],c.get('contain',0.7))
    fz=fuse_new if c.get('fuse') in ('new','absorb') else fuse_old
    out=fz(ps,fs)
    if c.get('fuse')=='absorb': out=absorb(out,c.get('absorb',0.5))
    return out,fs
for n,i in enumerate(ids+neg):
    img=load(i); boxes=[a['bbox'] for a in per.get(i,[])]
    for kind in ['post','reels']:
        scr,gts=layout(img,boxes,kind)
        for c in CONFIGS:
            st=c['step']; o=st//2; fr=np.ascontiguousarray(scr[o::st,o::st]); fh,fw=fr.shape[:2]
            subj,fs=run(c,fr,(i,kind)); r=R[c['name']]
            gs=[[v/st for v in g] for g in gts]
            for s in subj:   # false blur = subject overlapping no labelled person
                if all(iou(s[0],g)<0.1 and coverage(g,[s[0]],fw,fh) in (None,0) for g in gs) or not gs:
                    if i in neg: r['fp_neg']+=1
                    else: r['fp_pos']+=1
            for g in gs:
                if g[3]-g[1]<60/st or g[1]>fh or g[3]<0: continue
                cov=coverage(g,[s[0] for s in subj],fw,fh)
                if cov is None: continue
                r['missed'].append(cov<0.1)
                # people whose face was detected in the top half of their box
                myf=[f for f in fs if g[0]<=(f[0][0]+f[0][2])/2<=g[2] and g[1]<=(f[0][1]+f[0][3])/2<=g[1]+0.5*(g[3]-g[1])]
                if not myf: continue
                r['face_people']+=1
                # wrongly unknown: a face-less subject covers most of this person
                if any(s[2] is None and iou(s[0],g)>0.4 for s in subj): r['face_unlinked']+=1
    if n%50==0: print('..',n,file=sys.stderr)
print(f"{len(ids)} photos with people, {len(neg)} without, 2 layouts each")
print(f"{'config':40s} {'missed':>7s} {'false blurs / no-people screen':>31s} {'false blurs / people screen':>28s} {'face seen but body unknown':>27s}")
for c in CONFIGS:
    r=R[c['name']]
    print(f"{c['name']:40s} {np.mean(r['missed'])*100:6.1f}% {r['fp_neg']/(2*len(neg)):31.2f} {r['fp_pos']/(2*len(ids)):28.2f} {r['face_unlinked']/max(1,r['face_people'])*100:26.1f}%")
