"""Coverage evaluation of the HalalBlur pipeline on COCO people placed on a simulated phone screen."""
import json, os, sys, numpy as np, cv2, urllib.request, mediapipe as mp, onnxruntime as ort
from mediapipe.tasks import python as mpt
from mediapipe.tasks.python import vision
S=os.path.dirname(os.path.abspath(__file__)); A='/Users/apple/Documents/HalalBlur/app/src/main/assets/'
W,H=1080,2400
ann=json.load(open(f'{S}/coco/annotations/instances_val2017.json'))
imgs={i['id']:i for i in ann['images']}
per={}
for a in ann['annotations']:
    if a['category_id']==1: per.setdefault(a['image_id'],[]).append(a)
ids=[i for i in sorted(per) if not any(a['iscrowd'] for a in per[i]) and 1<=len(per[i])<=8
     and max(a['bbox'][3]/imgs[i]['height'] for a in per[i])>0.3][:int(os.environ.get('N',150))]
os.makedirs(f'{S}/coco/img',exist_ok=True)
def load(i):
    p=f"{S}/coco/img/{imgs[i]['file_name']}"
    if not os.path.exists(p): urllib.request.urlretrieve(imgs[i]['coco_url'],p)
    return cv2.imread(p)
def layout(img,boxes,kind):
    h,w=img.shape[:2]; scr=np.full((H,W,3),245,np.uint8)
    if kind=='post':   # feed post: full width, 300px from top
        s=W/w; nh=min(int(h*s),H-300); scr[300:300+nh]=cv2.resize(img,(W,int(h*s)))[:nh]; ox,oy=0,300
    else:              # reels: cover the screen, centre crop
        s=max(W/w,H/h); r=cv2.resize(img,(int(w*s)+1,int(h*s)+1)); ox=(r.shape[1]-W)//2; oy=(r.shape[0]-H)//2
        scr=r[oy:oy+H,ox:ox+W].copy(); ox,oy=-ox,-oy
    b=[[x*s+ox,y*s+oy,(x+bw)*s+ox,(y+bh)*s+oy] for x,y,bw,bh in boxes]
    return scr,b
def mpdet(model,thr=0.1):
    o=vision.ObjectDetectorOptions(base_options=mpt.BaseOptions(model_asset_path=S+'/models/'+model),score_threshold=thr,max_results=25,category_allowlist=['person'])
    return vision.ObjectDetector.create_from_options(o)
dets={m:mpdet(m) for m in ['efficientdet_lite0_int8.tflite','efficientdet_lite0_float16.tflite']}
def persons(frame,model,tiles):
    d=dets[model]; out=[]
    regions=[(0,0,frame.shape[1],frame.shape[0])]
    if tiles:
        fw,fh=frame.shape[1],frame.shape[0]; t=fw; y=0
        while True:
            regions.append((0,y,fw,min(fh,y+t)))
            if y+t>=fh: break
            y=min(y+int(t*0.75),fh-t)
    for x0,y0,x1,y1 in regions:
        crop=np.ascontiguousarray(cv2.cvtColor(frame[y0:y1,x0:x1],cv2.COLOR_BGR2RGB))
        r=d.detect(mp.Image(image_format=mp.ImageFormat.SRGB,data=crop))
        for e in r.detections:
            bb=e.bounding_box; out.append(([bb.origin_x+x0,bb.origin_y+y0,bb.origin_x+bb.width+x0,bb.origin_y+bb.height+y0],e.categories[0].score))
    return nms(out,0.5)
def iou(a,b):
    iw=min(a[2],b[2])-max(a[0],b[0]); ih=min(a[3],b[3])-max(a[1],b[1])
    if iw<=0 or ih<=0: return 0
    i=iw*ih; return i/((a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-i)
def nms(ds,t):
    ds=sorted(ds,key=lambda d:-d[1]); k=[]
    for d in ds:
        if all(iou(d[0],e[0])<=t for e in k): k.append(d)
    return k
det=ort.InferenceSession(A+'det_500m.onnx')
def faces(frame,thr=0.5,maxside=800):
    h,w=frame.shape[:2]; sc=min(1,maxside/max(h,w)); iw=int(np.ceil(w*sc/32)*32); ih=int(np.ceil(h*sc/32)*32)
    can=np.zeros((ih,iw,3),np.uint8); r=cv2.resize(frame,(int(w*sc),int(h*sc)),interpolation=cv2.INTER_NEAREST); can[:r.shape[0],:r.shape[1]]=r
    blob=((cv2.cvtColor(can,cv2.COLOR_BGR2RGB).astype(np.float32)-127.5)/128).transpose(2,0,1)[None]
    o=det.run(None,{det.get_inputs()[0].name:blob}); out=[]
    for k,s in enumerate([8,16,32]):
        fw=iw//s; sc_=o[k][:,0]; bb=o[k+3]*s
        for i in np.where(sc_>=thr)[0]:
            c=i//2; cx=(c%fw)*s; cy=(c//fw)*s
            out.append(([(cx-bb[i,0])/sc,(cy-bb[i,1])/sc,(cx+bb[i,2])/sc,(cy+bb[i,3])/sc],float(sc_[i])))
    return nms(out,0.4)
def head(f): w,h=f[2]-f[0],f[3]-f[1]; return [f[0]-.45*w,f[1]-.65*h,f[2]+.45*w,f[3]+.9*h]
def fuse(ps,fs):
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
    out=[]
    for (p,s),f in zip(ps,owner):
        b=p if f is None else [min(p[0],head(f[0])[0]),min(p[1],head(f[0])[1]),max(p[2],head(f[0])[2]),max(p[3],head(f[0])[3])]
        out.append((b,max(s,f[1] if f else 0)))
    out+=[(head(f[0]),f[1]) for f in left]
    return out
def coverage(gt,boxes,fw,fh):
    m=np.zeros((fh,fw),bool)
    for b in boxes:
        pad=0.05*max(b[2]-b[0],b[3]-b[1])+3
        x0,y0,x1,y1=[int(round(v)) for v in (b[0]-pad,b[1]-pad,b[2]+pad,b[3]+pad)]
        m[max(0,y0):max(0,y1),max(0,x0):max(0,x1)]=True
    x0,y0,x1,y1=[int(round(v)) for v in gt]; x0=max(0,x0);y0=max(0,y0);x1=min(fw,x1);y1=min(fh,y1)
    if x1<=x0 or y1<=y0: return None
    return m[y0:y1,x0:x1].mean()
CONFIGS=json.loads(os.environ['CONFIGS'])
res={c['name']:[] for c in CONFIGS}; cache={}
for n,i in enumerate(ids):
    img=load(i); boxes=[a['bbox'] for a in per[i]]
    for kind in ['post','reels']:
        scr,gts=layout(img,boxes,kind)
        for c in CONFIGS:
            st=c['step']; o=st//2; fr=np.ascontiguousarray(scr[o::st,o::st]); fh,fw=fr.shape[:2]
            key=(i,kind,st,c['model'],c['tiles'])
            if key not in cache: cache[key]=(persons(fr,c['model'],c['tiles']),faces(fr))
            ps,fs=cache[key]
            ps=[p for p in ps if p[1]>=c['pthr']]
            subj=[s for s in fuse(ps,fs) if s[1]>=c['track']]
            for g in gts:
                gs=[v/st for v in g]
                if gs[3]-gs[1] < 60/st or gs[1]>fh or gs[3]<0: continue  # ignore people under 60 screen px tall / off screen
                cov=coverage(gs,[s[0] for s in subj],fw,fh)
                if cov is not None: res[c['name']].append((kind,cov,(g[3]-g[1])))
    if n%25==0: print('..',n,file=sys.stderr)
print(f"{len(ids)} images, people >=60px tall on screen")
print(f"{'config':34s} {'layout':6s} {'people':>6s} {'mostly covered(>=70%)':>22s} {'fully missed(<10%)':>19s}")
for c in CONFIGS:
    for kind in ['post','reels','all']:
        r=[x for x in res[c['name']] if kind=='all' or x[0]==kind]; cv=np.array([x[1] for x in r])
        print(f"{c['name']:34s} {kind:6s} {len(r):6d} {np.mean(cv>=0.7)*100:21.1f}% {np.mean(cv<0.1)*100:18.1f}%")
