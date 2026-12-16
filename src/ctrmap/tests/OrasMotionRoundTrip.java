package ctrmap.tests;

import ctrmap.formats.animation.*;
import java.nio.file.*;

/** Optional integration check, using an extracted game and a matching user action. */
public final class OrasMotionRoundTrip {
    public static void main(String[] args) throws Exception {
        if(args.length!=8)throw new IllegalArgumentException("RomFS FIELD|BATTLE entry template slot file.p3a newModFolder decoded.p3a");
        AnimationBank bank=new AnimationBank(Paths.get(args[0]),AnimationBank.Kind.valueOf(args[1]),Integer.parseInt(args[2]));
        int template=Integer.parseInt(args[3]), slot=Integer.parseInt(args[4]);
        MotionData source=bank.read(template), data=MotionData.read(Paths.get(args[5]));
        AnimationBank.Result result=bank.build(Paths.get(args[6]),template,slot,data);
        double error=0;
        for(String joint:data.tracks.keySet()) for(int i=0;i<data.frames;i++) for(int c=0;c<9;c++){
            double delta=result.decoded.tracks.get(joint)[i][c]-data.tracks.get(joint)[i][c];
            if(c>=3&&c<6)delta=Math.IEEEremainder(delta,2*Math.PI);
            error=Math.max(error,Math.abs(delta));
        }
        if(!(error<0.0001))throw new AssertionError("Maximum component error "+error);
        result.decoded.write(Paths.get(args[7]));
        System.out.println(bank.kind+" "+bank.entry+" #"+slot+"  "+bank.rig.names.length+" joints  "+
            source.frames+" -> "+data.frames+" samples  "+result.bytes+" bytes  max error "+error+"  "+result.path);
    }
}
