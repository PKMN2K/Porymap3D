package ctrmap.formats.animation;

import ctrmap.formats.containers.ContainerBytes;
import static ctrmap.util.LittleEndian.*;
import java.util.Arrays;

/** MM and BS contain a sparse GF1 directory. Zero offsets are unused IDs, never an end offset. */
public final class MotionPack {
    private final byte[] entry;
    private final int begin,end,part;
    private final int[] offsets,outer;
    public final int count;

    public MotionPack(byte[] raw,boolean battle) {
        String tag=battle?"BS":"MM";
        if (raw==null || raw.length<16 || raw[0]!=tag.charAt(0) || raw[1]!=tag.charAt(1))
            throw new IllegalArgumentException("Expected a "+tag+" trainer container.");
        entry=raw;
        part=battle?0:1;
        outer=ContainerBytes.offsets(raw);
        if (outer!=null && outer.length<=part+1) throw new IllegalArgumentException("This entry has no motion bank.");
        if (outer==null || outer[0]<4+4*outer.length || outer[outer.length-1]!=raw.length)
            throw new IllegalArgumentException("Damaged container index.");
        int prev=0;
        for(int p:outer) {
            if(p<prev || (p&127)!=0) throw new IllegalArgumentException("Unexpected trainer container alignment.");
            prev=p;
        }
        begin=outer[part]; end=outer[part+1];
        if(end-begin<16) throw new IllegalArgumentException("This entry has no motion bank.");
        count=i32(raw,begin);
        if(count<2 || count>4096 || (count+2)*4>end-begin) throw new IllegalArgumentException("Invalid motion count.");
        offsets=new int[count+1];
        prev=0;
        for(int i=0;i<=count;i++){
            int p=i32(raw,begin+4+4*i);
            if(p==0 && i>0 && i<count)continue;
            if(p<=prev || (p&3)!=0 || p>end-begin || (i==0 && p!=8+count*4))
                throw new IllegalArgumentException("Unsupported or damaged animation directory.");
            offsets[i]=p;
            prev=p;
        }
        if(end-begin-prev>=128)throw new IllegalArgumentException("Unexpected motion suffix.");
        for(int i=begin+prev;i<end;i++) if(raw[i]!=0 && raw[i]!=(byte)0xff)
            throw new IllegalArgumentException("Unknown trailing motion data.");
    }
    public boolean used(int id) { return id>=0 && id<count && offsets[id]!=0; }
    private int next(int id) {
        while(++id<count && offsets[id]==0) {}
        return offsets[id];
    }
    public int samples(int slot) {
        if(slot<=0 || !used(slot))return 0;
        if(next(slot)-offsets[slot]<4) throw new IllegalArgumentException("Truncated clip.");
        return 1+u16(entry,begin+offsets[slot]+2);
    }
    public byte[] data(int id) {
        if(!used(id)) throw new IllegalArgumentException("No data in slot "+id);
        return Arrays.copyOfRange(entry,begin+offsets[id],begin+next(id));
    }
    public byte[] insert(int id,byte[] clip) {
        if(id<1 || id>=count || clip.length<4 || clip.length>16*1024*1024 || clip.length%4!=0)
            throw new IllegalArgumentException("Invalid destination or motion length.");
        int after=next(id), start=used(id)?offsets[id]:after, delta=clip.length-(after-start);
        int newEnd=begin+((offsets[count]+delta+127)&~127);
        byte[] out=new byte[entry.length+newEnd-end];
        System.arraycopy(entry,0,out,0,begin+start);
        System.arraycopy(clip,0,out,begin+start,clip.length);
        System.arraycopy(entry,begin+after,out,begin+after+delta,offsets[count]-after);
        System.arraycopy(entry,end,out,newEnd,entry.length-end);
        putI32(out,begin+4+4*id,start);
        for(int i=id+1;i<=count;i++) if(offsets[i]!=0)putI32(out,begin+4+4*i,offsets[i]+delta);
        for(int i=part+1;i<outer.length;i++)putI32(out,4+i*4,outer[i]+newEnd-end);
        return out;
    }

    public void verify(byte[] revised,int slot,byte[] expected) {
        MotionPack check=new MotionPack(revised,part==0);
        if(check.count!=count || check.outer.length!=outer.length || !Arrays.equals(check.data(slot),expected))
            throw new IllegalStateException("Repacked animation differs from the preview.");
        for(int i=0;i<count;i++)if(i!=slot && (used(i)!=check.used(i) || used(i)&&!Arrays.equals(data(i),check.data(i))))
            throw new IllegalStateException("Repack changed another animation.");
        for(int i=0;i<outer.length-1;i++) if(i!=part &&
                !Arrays.equals(ContainerBytes.subfile(entry,i),ContainerBytes.subfile(revised,i)))
            throw new IllegalStateException("Repack changed another trainer resource.");
    }
}
