package ctrmap.formats.animation;

import java.util.*;

/** Non-destructive pose offsets in local degrees and native translation units, interpolated per joint. */
public final class PoseKeys {
    private final MotionData base;
    private final Map<String,TreeMap<Integer,float[]>> keys=new LinkedHashMap<>();
    public PoseKeys(MotionData base){this.base=base;}
    public void put(String joint,int frame,float[] offset) {
        if(!base.tracks.containsKey(joint)||frame<0||frame>=base.frames||offset.length!=6)
            throw new IllegalArgumentException("Invalid keyframe.");
        for(float v:offset) if(!Float.isFinite(v))throw new IllegalArgumentException("Use finite values.");
        keys.computeIfAbsent(joint,k->new TreeMap<>()).put(frame,offset.clone());
    }
    public void remove(String joint,int frame) {
        TreeMap<Integer,float[]> m=keys.get(joint);
        if(m!=null){m.remove(frame);if(m.isEmpty())keys.remove(joint);}
    }
    public Set<Integer> indices(String joint) {
        return keys.containsKey(joint)?Collections.unmodifiableSet(keys.get(joint).keySet()):Collections.emptySet();
    }
    public float[] offset(String joint,int frame) {
        TreeMap<Integer,float[]> m=keys.get(joint);
        if(m==null)return new float[6];
        if(m.containsKey(frame))return m.get(frame).clone();
        Map.Entry<Integer,float[]> lo=m.floorEntry(frame),hi=m.ceilingEntry(frame);
        float t=(float)(frame-(lo==null?0:lo.getKey()))/((hi==null?base.frames-1:hi.getKey())-(lo==null?0:lo.getKey()));
        t=t*t*(3-2*t);
        float[] out=new float[6];
        for(int k=0;k<6;k++)out[k]=(lo==null?0:lo.getValue()[k]*(1-t))+(hi==null?0:hi.getValue()[k]*t);
        return out;
    }
    public MotionData bake() {
        if(keys.isEmpty())return base;
        Map<String,float[][]> tracks=new LinkedHashMap<>(base.tracks);
        for(String name:keys.keySet()) {
            float[][] data=new float[base.frames][];
            for(int i=0;i<base.frames;i++) {
                float[] v=base.tracks.get(name)[i].clone(), d=offset(name,i);
                for(int k=0;k<3;k++){v[3+k]+=Math.toRadians(d[k]);v[6+k]+=d[3+k];}
                data[i]=v;
            }
            tracks.put(name,data);
        }
        return new MotionData(base.name,base.fps,tracks);
    }
}
