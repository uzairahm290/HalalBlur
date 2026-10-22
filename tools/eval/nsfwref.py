import numpy as np, cv2, onnxruntime as ort, glob, json
from nudenet import NudeDetector
LABELS=["FEMALE_GENITALIA_COVERED","FACE_FEMALE","BUTTOCKS_EXPOSED","FEMALE_BREAST_EXPOSED","FEMALE_GENITALIA_EXPOSED","MALE_BREAST_EXPOSED","ANUS_EXPOSED","FEET_EXPOSED","BELLY_COVERED","FEET_COVERED","ARMPITS_COVERED","ARMPITS_EXPOSED","FACE_MALE","BELLY_EXPOSED","MALE_GENITALIA_EXPOSED","ANUS_COVERED","FEMALE_BREAST_COVERED","BUTTOCKS_COVERED"]
sess=ort.InferenceSession('models/nudenet_320n.onnx')
def mine(img,W,H,square_pad):
    h,w=img.shape[:2]
    if square_pad:  # official: pad bottom/right to square, then stretch to W x H
        m=max(h,w); pad=np.zeros((m,m,3),np.uint8); pad[:h,:w]=img; sx=sy=m
        src=pad
    else:            # app: stretch the frame straight to W x H (aspect kept by choosing W,H)
        src=img; sx,sy=w,h
    inp=cv2.resize(src,(W,H),interpolation=cv2.INTER_LINEAR)
    x=cv2.cvtColor(inp,cv2.COLOR_BGR2RGB).astype(np.float32).transpose(2,0,1)[None]/255.0
    out=sess.run(None,{'images':x})[0][0].T
    res=[]
    for r in out:
        c=int(np.argmax(r[4:])); s=float(r[4+c])
        if s<0.25: continue
        cx,cy,bw,bh=r[:4]
        res.append(([(cx-bw/2)*sx/W,(cy-bh/2)*sy/H,(cx+bw/2)*sx/W,(cy+bh/2)*sy/H],s,c))
    res.sort(key=lambda t:-t[1]); keep=[]
    def iou(a,b):
        iw=min(a[2],b[2])-max(a[0],b[0]); ih=min(a[3],b[3])-max(a[1],b[1])
        if iw<=0 or ih<=0: return 0
        i=iw*ih; return i/((a[2]-a[0])*(a[3]-a[1])+(b[2]-b[0])*(b[3]-b[1])-i)
    for d in res:
        if all(iou(d[0],k[0])<=0.45 for k in keep): keep.append(d)
    return keep
if __name__=='__main__':
    off=NudeDetector()
    files=sorted(glob.glob('coco/img/*.jpg'))[:60]+['img/t1.jpg','img/bus.jpg']
    agree=tot=0
    for f in files:
        img=cv2.imread(f)
        o=sorted([(d['class'],round(d['score'],2)) for d in off.detect(f)])
        m=sorted([(LABELS[c],round(s,2)) for b,s,c in mine(img,320,320,True)])
        tot+=1; agree+= (o==m)
        if o!=m: print('DIFF',f,o,m)
    print(f'{agree}/{tot} images: identical classes and scores to the official package')
    ex=[(f,mine(cv2.imread(f),320,320,True)) for f in files]
    print('example', [(LABELS[c],round(s,2)) for f,d in ex[:40] for b,s,c in d][:12])
