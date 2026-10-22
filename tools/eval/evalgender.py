import io, sys, numpy as np, pandas as pd, cv2, importlib.util
from PIL import Image
sys.argv=['x']; spec=importlib.util.spec_from_file_location('ref','ref.py'); ref=importlib.util.module_from_spec(spec); spec.loader.exec_module(ref)
import nsfwref as R
d=pd.read_parquet('fairface/val.parquet')
d=d.sample(n=int(sys.argv[1]) if len(sys.argv)>1 else 4000, random_state=0) if False else d.sample(n=4000, random_state=0)
RACES=['East Asian','Indian','Black','White','Middle Eastern','Latino','Southeast Asian']
rows=[]
for k,(_,r) in enumerate(d.iterrows()):
    img=cv2.cvtColor(np.array(Image.open(io.BytesIO(r['image']['bytes'])).convert('RGB')),cv2.COLOR_RGB2BGR)
    # Shrink so the face is ~60 px, typical of a phone feed on the analysis grid, then put it on a grey screen.
    small=cv2.resize(img,(90,90),interpolation=cv2.INTER_AREA)
    canvas=np.full((300,200,3),128,np.uint8); canvas[60:150,55:145]=small
    faces=ref.detect(canvas,size=320)
    if not faces: rows.append((r['gender'],r['race'],np.nan,np.nan)); continue
    b,s=max(faces,key=lambda t:t[1])
    g=2*ref.gender(canvas,b)[1]
    nn=[(R.LABELS[c],sc) for bb,sc,c in R.mine(canvas,224,320,False) if R.LABELS[c] in ('FACE_FEMALE','FACE_MALE')]
    m=max([sc for l,sc in nn if l=='FACE_MALE'],default=0); f=max([sc for l,sc in nn if l=='FACE_FEMALE'],default=0)
    rows.append((r['gender'],r['race'],g,m-f))
    if k%500==0: print('..',k,file=sys.stderr)
df=pd.DataFrame(rows,columns=['female','race','g','nn']).dropna()
df.to_csv('fairface/scores.csv',index=False)
print(len(df),'faces detected of',len(rows))
W=df[df.female==1]; M=df[df.female==0]
print('genderage accuracy (sign): %.1f%%'%(100*np.mean((df.g<0)==(df.female==1))))
print('NudeNet face accuracy (sign, where it saw a face): %.1f%% on %d'%(100*np.mean(((df.nn<0)==(df.female==1))[df.nn!=0]),(df.nn!=0).sum()))
def table(name,score):
    print('\n'+name)
    print(f"{'unblur if male-score >=':>24s} {'women left unblurred':>21s} {'men kept blurred':>17s}")
    for t in [0,1.5,2,3,4,5]:
        print(f"{t:24.1f} {np.mean(score(W)>=t)*100:20.2f}% {np.mean(score(M)<t)*100:16.1f}%")
table('InsightFace genderage alone', lambda x:x.g)
table('genderage + 3 x NudeNet (male-female face score)', lambda x:x.g+3*x.nn)
print('\nWomen left unblurred by ethnicity at threshold 3, genderage alone vs combined:')
for i,n in enumerate(RACES):
    w=W[W.race==i]; print(f"  {n:16s} {np.mean(w.g>=3)*100:5.2f}%   {np.mean(w.g+3*w.nn>=3)*100:5.2f}%   (n={len(w)})")
