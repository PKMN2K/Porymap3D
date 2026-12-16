package ctrmap.formats.animation;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** A sampled, editable trainer action. Component order is scale, rotation, translation, XYZ. */
public final class MotionData {
    public static final int MAX_FRAMES = 4096;
    public final String name;
    public final float fps;
    public final int frames;
    public final Map<String,float[][]> tracks;

    public MotionData(String name, float fps, Map<String,float[][]> tracks) {
        checkName(name);
        if (tracks.isEmpty() || tracks.size()>256) throw new IllegalArgumentException("Choose an action with 1–256 joints.");
        this.frames=tracks.values().iterator().next().length;
        if (frames<2 || frames>MAX_FRAMES || !Float.isFinite(fps) || fps<1 || fps>240)
            throw new IllegalArgumentException("Expected 2–4096 samples at 1–240 fps.");
        for (Map.Entry<String,float[][]> e:tracks.entrySet()) {
            checkName(e.getKey());
            if (e.getValue().length!=frames) throw new IllegalArgumentException("Inconsistent joint duration.");
            for (float[] v:e.getValue()) {
                if (v==null || v.length!=9) throw new IllegalArgumentException("Missing samples on "+e.getKey());
                for(float f:v) if(!Float.isFinite(f) || Math.abs(f)>100000)
                    throw new IllegalArgumentException("Invalid transform on "+e.getKey());
            }
        }
        this.name=name;
        this.fps=fps;
        this.tracks=Collections.unmodifiableMap(new LinkedHashMap<>(tracks));
    }
    private static void checkName(String s) {
        if (s==null || s.trim().isEmpty() || s.length()>255 || s.matches("(?s).*\\p{Cntrl}.*"))
            throw new IllegalArgumentException("An action or bone name is blank, too long, or contains a control character.");
    }
    public MotionData retime(int samples, float rate) {
        if(samples<2 || samples>MAX_FRAMES) throw new IllegalArgumentException("Length must be 2–4096 samples.");
        Map<String,float[][]> out=new LinkedHashMap<>();
        for(String bone:tracks.keySet()) {
            float[][] src=tracks.get(bone), dst=new float[samples][9];
            out.put(bone,dst);
            for(int i=0;i<samples;i++) {
                double at=(double)i*(frames-1)/(samples-1);
                int a=(int)at, b=Math.min(a+1,frames-1);
                for (int k=0;k<9;k++) {
                    double diff=src[b][k]-src[a][k];
                    if(k>=3 && k<=5 && Math.abs(diff)>Math.PI) diff=Math.IEEEremainder(diff,Math.PI*2);
                    dst[i][k]=(float)(src[a][k]+diff*(at-a));
                }
            }
        }
        return new MotionData(name,rate,out);
    }

    public static MotionData read(Path path) throws IOException {
        if (Files.size(path)>64*1024*1024) throw new IOException("Action file exceeds 64 MiB.");
        try(BufferedReader r=Files.newBufferedReader(path,StandardCharsets.UTF_8)) {
            String first=r.readLine();
            String[] h=first==null?new String[0]:first.split("\t",-1);
            if(h.length!=5 || !"P3A".equals(h[0]) || !"1".equals(h[1])) throw new IOException("Expected Porymap3D action v1.");
            int count=Integer.parseInt(h[2]);
            if(count<2 || count>MAX_FRAMES) throw new IOException("Action must have 2–4096 samples.");
            Map<String,float[][]> out=new LinkedHashMap<>();
            int line=1;
            for(String row;(row=r.readLine())!=null;) {
                line++;
                String[] f=row.split("\t",-1);
                if(f.length!=11) throw new IOException("Expected a joint, sample and nine components at line "+line);
                if(!out.containsKey(f[0]) && out.size()>=256) throw new IOException("Too many joints.");
                int i=Integer.parseInt(f[1]);
                float[][] data=out.computeIfAbsent(f[0],k->new float[count][]);
                if(i<0 || i>=count || data[i]!=null) throw new IOException("Duplicate or invalid sample at line "+line);
                data[i]=new float[9];
                for(int k=0;k<9;k++) data[i][k]=Float.parseFloat(f[k+2]);
            }
            return new MotionData(h[4],Float.parseFloat(h[3]),out);
        } catch(IllegalArgumentException ex) { throw new IOException("Invalid action. "+ex.getMessage(),ex); }
    }
    public void write(Path file) throws IOException {
        Path tmp=Files.createTempFile(file.toAbsolutePath().getParent(),".action-",".tmp");
        try {
            try(BufferedWriter w=Files.newBufferedWriter(tmp,StandardCharsets.UTF_8)) {
                w.write("P3A\t1\t"+frames+"\t"+fps+"\t"+name+"\n");
                for(String bone:tracks.keySet()) {
                    float[][] data=tracks.get(bone);
                    for(int i=0;i<frames;i++){
                        w.write(bone+"\t"+i);
                        for(float f:data[i]) w.write("\t"+Float.toString(f));
                        w.write("\n");
                    }
                }
            }
            try { Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch(AtomicMoveNotSupportedException ex) { Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }
}
