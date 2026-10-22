import sys, numpy as np, cv2, onnxruntime as ort
M='models/buffalo_s/'
det=ort.InferenceSession(M+'det_500m.onnx'); ga=ort.InferenceSession(M+'genderage.onnx')
def detect(img, size=640, thr=0.5):
    h,w=img.shape[:2]; sc=size/max(h,w)
    nh,nw=int(round(h*sc)),int(round(w*sc))
    canvas=np.zeros((size,size,3),np.uint8); canvas[:nh,:nw]=cv2.resize(img,(nw,nh))
    blob=((cv2.cvtColor(canvas,cv2.COLOR_BGR2RGB).astype(np.float32)-127.5)/128).transpose(2,0,1)[None]
    outs=det.run(None,{det.get_inputs()[0].name:blob})
    boxes=[];scores=[]
    for i,s in enumerate([8,16,32]):
        sc_,bb=outs[i][:,0],outs[i+3]*s
        fh,fw=size//s,size//s
        yy,xx=np.mgrid[:fh,:fw]; ctr=np.stack([xx,yy],-1).reshape(-1,2).astype(np.float32)*s
        ctr=np.repeat(ctr,2,axis=0)
        k=sc_>=thr
        b=np.concatenate([ctr-bb[:,:2],ctr+bb[:,2:]],1)[k]/sc
        boxes.append(b);scores.append(sc_[k])
    boxes=np.concatenate(boxes);scores=np.concatenate(scores)
    idx=cv2.dnn.NMSBoxes([[b[0],b[1],b[2]-b[0],b[3]-b[1]] for b in boxes.tolist()],scores.tolist(),thr,0.4)
    return [(boxes[i],scores[i]) for i in np.array(idx).flatten()]
def gender(img,b):
    w,h=b[2]-b[0],b[3]-b[1]; cx,cy=(b[0]+b[2])/2,(b[1]+b[3])/2; s=96/(max(w,h)*1.5)
    Mx=np.array([[s,0,48-cx*s],[0,s,48-cy*s]],np.float32)
    crop=cv2.warpAffine(img,Mx,(96,96),borderValue=0)
    blob=cv2.cvtColor(crop,cv2.COLOR_BGR2RGB).astype(np.float32).transpose(2,0,1)[None]
    return ga.run(None,{'data':blob})[0][0]
for f in sys.argv[1:]:
    img=cv2.imread(f); r=detect(img); print(f, len(r),'faces')
    for b,s in sorted(r,key=lambda t:t[0][0]):
        p=gender(img,b); print('  x=%4d y=%4d w=%3d score=%.2f  out=%s -> %s age %d'%(b[0],b[1],b[2]-b[0],s,np.round(p[:2],3),'M' if p[1]>p[0] else 'F',p[2]*100))
