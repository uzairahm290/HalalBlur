import json, os, sys, time, numpy as np, cv2, mediapipe as mp
from mediapipe.tasks import python as mpt
from mediapipe.tasks.python import vision
S=os.path.dirname(os.path.abspath(__file__))
ann=json.load(open(f'{S}/coco/annotations/instances_val2017.json')); imgs={i['id']:i for i in ann['images']}
per={}
for a in ann['annotations']:
    if a['category_id']==1 and not a['iscrowd'] and isinstance(a['segmentation'],list): per.setdefault(a['image_id'],[]).append(a)
ids=[i for i in sorted(per) if os.path.exists(f"{S}/coco/img/{imgs[i]['file_name']}")][:150]
def seg(m): return vision.ImageSegmenter.create_from_options(vision.ImageSegmenterOptions(base_options=mpt.BaseOptions(model_asset_path=f'{S}/models/{m}'),output_confidence_masks=True,output_category_mask=False))
models={'selfie_segmenter':seg('selfie_segmenter.tflite')}
GRID=[(sq,fb) for sq in (False,True) for fb in (0,0.35,0.5)]
def person_prob(name,r):
    cm=r.confidence_masks
    if name=='selfie_multiclass': return 1-cm[0].numpy_view()
    if name=='selfie_segmenter': return cm[0].numpy_view()
    return cm[15].numpy_view()
STEP=4; stats={'box':[]}; tms={}
for i in ids:
    img=cv2.imread(f"{S}/coco/img/{imgs[i]['file_name']}"); h,w=img.shape[:2]
    s=1080/w; sc=cv2.resize(img,(1080,int(h*s)))[2::STEP,2::STEP]  # like the post layout, sampled
    k=s/STEP
    for a in per[i]:
        x,y,bw,bh=[v*k for v in a['bbox']]
        if bh<60/STEP*1.5: continue
        gt=np.zeros(sc.shape[:2],np.uint8)
        for poly in a['segmentation']:
            p=(np.array(poly).reshape(-1,2)*k).astype(np.int32); cv2.fillPoly(gt,[p],1)
        pad=0.08*max(bw,bh)+3
        x0,y0,x1,y1=int(max(0,x-pad)),int(max(0,y-pad)),int(min(sc.shape[1],x+bw+pad)),int(min(sc.shape[0],y+bh+pad))
        crop=np.ascontiguousarray(cv2.cvtColor(sc[y0:y1,x0:x1],cv2.COLOR_BGR2RGB)); g=gt[y0:y1,x0:x1].astype(bool)
        if g.sum()<30: continue
        stats['box'].append((1.0,(~g).mean()))
        ch,cw=crop.shape[:2]; side=max(ch,cw)
        sqc=np.zeros((side,side,3),np.uint8); oy=(side-ch)//2; ox=(side-cw)//2; sqc[oy:oy+ch,ox:ox+cw]=crop
        probs={}
        r=models['selfie_segmenter'].segment(mp.Image(image_format=mp.ImageFormat.SRGB,data=crop)); probs[False]=cv2.resize(person_prob('selfie_segmenter',r),(cw,ch))
        r=models['selfie_segmenter'].segment(mp.Image(image_format=mp.ImageFormat.SRGB,data=sqc)); probs[True]=cv2.resize(person_prob('selfie_segmenter',r),(side,side))[oy:oy+ch,ox:ox+cw]
        for sq,fb in GRID:
            pm=probs[sq]>0.2; d=max(1,int(0.07*max(ch,cw)))
            pm=cv2.dilate(pm.astype(np.uint8),np.ones((2*d+1,2*d+1),np.uint8))>0
            if pm.mean()<fb: pm[:]=True
            stats.setdefault(f"{'square' if sq else 'stretch'} fallback<{fb}",[]).append((pm[g].mean(),(pm&~g).sum()/pm.size))
print(f"{len(stats['box'])} people")
print(f"{'method':18s} {'person pixels hidden':>21s} {'people >=95% hidden':>20s} {'background blurred':>19s} {'ms/crop (Mac)':>14s}")
for n,v in stats.items():
    a=np.array(v); t=np.mean(tms[n])*1000 if n in tms else 0
    print(f"{n:18s} {a[:,0].mean()*100:20.1f}% {np.mean(a[:,0]>=0.95)*100:19.1f}% {a[:,1].mean()*100:18.1f}% {t:13.1f}")
