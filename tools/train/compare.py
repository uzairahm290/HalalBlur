"""Compare gender models through the app's exact pipeline on held-out FairFace faces at phone size."""
import io, sys, numpy as np, pandas as pd, cv2, onnxruntime as ort, importlib.util
from PIL import Image
sys.argv=['x']; spec=importlib.util.spec_from_file_location('ref','../ref.py'); ref=importlib.util.module_from_spec(spec); spec.loader.exec_module(ref)
import os
models={'InsightFace genderage (current)':('../models/buffalo_s/genderage.onnx','diff')}
for f in sorted(os.listdir('.')):
    if f.startswith('halalblur_gender_') and f.endswith('.onnx'): models['HalalBlur '+f[17:-5]]=(f,'logit')
sess={k:(ort.InferenceSession(p),kind) for k,(p,kind) in models.items()}
def crop(img,b):
    w,h=b[2]-b[0],b[3]-b[1]; cx,cy=(b[0]+b[2])/2,(b[1]+b[3])/2; s=96/(max(w,h)*1.5)
    M=np.array([[s,0,48-cx*s],[0,s,48-cy*s]],np.float32)
    c=cv2.warpAffine(img,M,(96,96),flags=cv2.INTER_LINEAR,borderValue=0)
    return cv2.cvtColor(c,cv2.COLOR_BGR2RGB).astype(np.float32).transpose(2,0,1)[None]
def score(k,x):
    s,kind=sess[k]; o=s.run(None,{s.get_inputs()[0].name:x})[0][0]
    return float(o[0]) if kind=='logit' else float(o[1]-o[0])
val=pd.read_parquet('../fairface/val.parquet')
val=val.drop(val.sample(n=3000,random_state=1).index).sample(n=3000,random_state=7)  # not the faces used for checkpoint selection
rows=[]
for size in (40,60,90):
    for _,r in val.iterrows():
        img=cv2.cvtColor(np.array(Image.open(io.BytesIO(r['image']['bytes'])).convert('RGB')),cv2.COLOR_RGB2BGR)
        sm=cv2.resize(img,(size*3//2,size*3//2),interpolation=cv2.INTER_AREA)  # face ~ size px
        cv=np.full((sm.shape[0]*3,sm.shape[1]*2,3),128,np.uint8); cv[sm.shape[0]:2*sm.shape[0],sm.shape[1]//2:sm.shape[1]//2+sm.shape[1]]=sm
        f=ref.detect(cv,size=320)
        if not f: continue
        b,_=max(f,key=lambda t:t[1]); x=crop(cv,b)
        rows.append(dict(size=size,female=r['gender'],race=r['race'],**{k:score(k,x) for k in sess}))
df=pd.DataFrame(rows)
print(f"{len(df)} detected faces ({len(val)} people x 3 sizes)")
for k in sess:
    print(f"\n{k}")
    for size in (40,60,90):
        d=df[df['size']==size]; print(f"  faces ~{size}px: accuracy {np.mean((d[k]>0)==(d.female==0))*100:.1f}%")
    W=df[df.female==1]; M=df[df.female==0]
    print(f"  {'unblur at':>10s} {'women left unblurred':>21s} {'men kept blurred':>17s}")
    for t in (2,3,4):
        print(f"  {t:10.1f} {np.mean(W[k]>=t)*100:20.2f}% {np.mean(M[k]<t)*100:16.1f}%")
RACES=['East Asian','Indian','Black','White','Middle Eastern','Latino','Southeast Asian']
print('\nAccuracy by ethnicity (all sizes):')
for i,n in enumerate(RACES):
    d=df[df.race==i]; print('  %-16s'%n+'  '.join(f"{k.split(' ')[0]} {np.mean((d[k]>0)==(d.female==0))*100:.1f}%" for k in sess))
# The failing TikTok screenshot (woman read as 87% male by genderage)
shot=cv2.imread('../t3.png'); grid=np.ascontiguousarray(shot[1::3,1::3]); f=ref.detect(grid)
b,_=max(f,key=lambda t:t[1]); x=crop(grid,b)
print('\nTikTok screenshot woman, male log-odds:', {k:round(score(k,x),2) for k in sess})
