import math, json, sys, glob
from collections import defaultdict
from PIL import Image

def convert(obj_glob, mesh_out, tex_out, size=26.0, flip180=False, max_tris=3000):
    objp = glob.glob(obj_glob, recursive=True)[0]
    V=[]; VT=[]; F=[]
    for l in open(objp):
        p=l.split()
        if not p: continue
        if p[0]=='v': V.append((float(p[1]),float(p[2]),float(p[3])))
        elif p[0]=='vt': VT.append((float(p[1]),float(p[2])))
        elif p[0]=='f':
            idx=[]
            for w in p[1:]:
                a=w.split('/')
                idx.append((int(a[0])-1, int(a[1])-1 if len(a)>1 and a[1] else 0))
            for i in range(1,len(idx)-1):
                F.append((idx[0],idx[i],idx[i+1]))
    xs=[v[0] for v in V]; ys=[v[1] for v in V]; zs=[v[2] for v in V]
    cx,cy,cz=(min(xs)+max(xs))/2,(min(ys)+max(ys))/2,(min(zs)+max(zs))/2
    ex=[max(xs)-min(xs),max(ys)-min(ys),max(zs)-min(zs)]
    la=ex.index(max(ex))
    def remap(v):
        x,y,z=v[0]-cx,v[1]-cy,v[2]-cz
        if la==0: x,z=-z,x
        elif la==1: y,z=z,y
        if flip180: x,z=-x,-z
        return (x,y,z)
    V=[remap(v) for v in V]
    sc=size/max(ex)
    V=[(x*sc,y*sc,z*sc) for x,y,z in V]
    def decim(res):
        mapped={}; acc=defaultdict(lambda:[0,0,0,0])
        for i,v in enumerate(V):
            k=(int(v[0]*res/size),int(v[1]*res/size),int(v[2]*res/size))
            mapped[i]=k; a=acc[k]; a[0]+=v[0];a[1]+=v[1];a[2]+=v[2];a[3]+=1
        pos={k:(a[0]/a[3],a[1]/a[3],a[2]/a[3]) for k,a in acc.items()}
        tris=[]; seen=set()
        for (a,b,c) in F:
            ka,kb,kc=mapped[a[0]],mapped[b[0]],mapped[c[0]]
            if len({ka,kb,kc})<3: continue
            sk=tuple(sorted((ka,kb,kc)))
            if sk in seen: continue
            seen.add(sk)
            tris.append(((pos[ka],VT[a[1]]),(pos[kb],VT[b[1]]),(pos[kc],VT[c[1]])))
        return tris
    if len(F)>max_tris:
        res=40; tris=decim(res)
        while len(tris)>max_tris and res>8: res-=4; tris=decim(res)
    else:
        tris=[((V[a[0]],VT[a[1]]),(V[b[0]],VT[b[1]]),(V[c[0]],VT[c[1]])) for (a,b,c) in F]
    out=[]
    for (p1,uv1),(p2,uv2),(p3,uv3) in tris:
        ux,uy,uz=p2[0]-p1[0],p2[1]-p1[1],p2[2]-p1[2]
        vx,vy,vz=p3[0]-p1[0],p3[1]-p1[1],p3[2]-p1[2]
        nx,ny,nz=uy*vz-uz*vy,uz*vx-ux*vz,ux*vy-uy*vx
        l=math.sqrt(nx*nx+ny*ny+nz*nz) or 1
        row=[]
        for (px,py,pz),(u,v) in ((p1,uv1),(p2,uv2),(p3,uv3)):
            row += [round(px,3),round(py,3),round(pz,3),round(u,4),round(1-v,4)]
        out.append(row+[round(nx/l,3),round(ny/l,3),round(nz/l,3)])
    json.dump({"tris":out}, open(mesh_out,"w"))
    texp = glob.glob(obj_glob.rsplit('/',1)[0] + "/**/*.png", recursive=True)[0]
    img=Image.open(texp).convert("RGBA")
    if img.width>1024: img=img.resize((1024,1024))
    img.save(tex_out)
    print(f"{mesh_out.split('/')[-1]}: {len(F)} → {len(out)} tris")

if __name__=="__main__":
    convert(sys.argv[1], sys.argv[2], sys.argv[3],
            size=float(sys.argv[4]) if len(sys.argv)>4 else 26.0,
            flip180=len(sys.argv)>5 and sys.argv[5]=="flip")
