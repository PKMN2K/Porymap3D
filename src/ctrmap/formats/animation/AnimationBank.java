package ctrmap.formats.animation;

import ctrmap.formats.garc.GARC;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Read a single trainer motion bank. Write a new LayeredFS archive without changing the input. */
public final class AnimationBank {
    public enum Kind {
        FIELD("Overworld","a/0/2/1",172), BATTLE("Battle","a/1/3/3",27);
        public final String label,path;
        public final int example;
        Kind(String label,String path,int example){this.label=label;this.path=path;this.example=example;}
        @Override public String toString(){return label;}
    }
    public final Kind kind;
    public final Path source;
    public final int entry;
    public final MotionPack pack;
    public final GfMotion.Skeleton rig;
    private final byte[] identity;
    private final byte[] skeleton;
    private static byte[] hash(Path p) throws IOException {
        try {
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            try(InputStream in=Files.newInputStream(p)) {
                byte[] buf=new byte[65536];
                for(int n;(n=in.read(buf))!=-1;)md.update(buf,0,n);
            }
            return md.digest();
        }catch(NoSuchAlgorithmException ex){throw new AssertionError(ex);}
    }
    public AnimationBank(Path romfs, Kind kind, int entry) throws IOException {
        this.kind=kind;
        this.entry=entry;
        this.source=romfs.resolve(kind.path).toRealPath();
        identity=hash(source);
        GARC archive=new GARC(source.toFile());
        if(archive.readableEntries!=-1 || entry<0 || entry>=archive.length)
            throw new IOException("Missing entry "+entry+" in "+kind.path+". Choose the correct extracted ORAS RomFS.");
        pack=new MotionPack(archive.getDecompressedEntry(entry),kind==Kind.BATTLE);
        skeleton=pack.data(0);
        rig=GfMotion.skeleton(skeleton);
        if(!Arrays.equals(identity,hash(source)))throw new IOException("Input archive changed while loading.");
    }
    public MotionData read(int slot) {
        if(slot<=0 || !pack.used(slot))throw new IllegalArgumentException("Select a populated motion first.");
        GfMotion.Clip c=GfMotion.read(skeleton,pack.data(slot));
        return new MotionData(kind.label+" "+entry+" slot "+slot,30,c.tracks);
    }
    public void validate(MotionData a) {
        Set<String> required=new LinkedHashSet<>(Arrays.asList(rig.names));
        Set<String> extra=new LinkedHashSet<>(a.tracks.keySet());
        extra.removeAll(required);
        required.removeAll(a.tracks.keySet());
        if(!required.isEmpty() || !extra.isEmpty()) {
            throw new IllegalArgumentException("Incompatible rig. Expected "+rig.names.length+" joints, found "+a.tracks.size()+"."
                +(required.isEmpty()?"":" Missing "+required.iterator().next()+".")
                +(extra.isEmpty()?"":" Unexpected "+extra.iterator().next()+".")+" Use the matching trainer and form.");
        }
    }
    public static final class Result {
        public final Path path;
        public final MotionData decoded;
        public final int bytes;
        Result(Path path,MotionData decoded,int bytes){ this.path=path;this.decoded=decoded;this.bytes=bytes; }
    }
    public Path target(Path mod) {
        return mod.toAbsolutePath().normalize().resolve("romfs").resolve(kind.path);
    }
    /** Supply a populated template even for an unused slot. The game selects actions by ID. */
    public Result build(Path mod,int template,int slot,MotionData action) throws IOException {
        validate(action);
        if(template<1 || !pack.used(template) || slot<1 || slot>=pack.count)
            throw new IllegalArgumentException("Invalid source or destination slot.");
        if(Math.abs(action.fps-30)>0.01f)throw new IllegalArgumentException("Resample to 30 fps first.");
        Path dest=target(mod);
        Path inputRoot=source;
        for(int i=0;i<4;i++) inputRoot=inputRoot.getParent();
        if(inputRoot==null || dest.startsWith(inputRoot))
            throw new IOException("Pick a separate output folder outside the source RomFS.");
        if(Files.exists(dest,LinkOption.NOFOLLOW_LINKS))
            throw new FileAlreadyExistsException("An archive already exists at "+dest+". Choose a new folder. To combine edits, load the prior mod's romfs first.");
        byte[] motion=GfMotion.replace(skeleton,pack.data(template),action.tracks);
        byte[] changed=pack.insert(slot,motion);
        pack.verify(changed,slot,motion);
        if(!Arrays.equals(identity,hash(source)))throw new IOException("Input archive changed. Reload it before building.");
        Files.createDirectories(dest.getParent());
        if(dest.getParent().toRealPath().startsWith(inputRoot))throw new IOException("Output resolves inside the input RomFS.");
        Path tmp=Files.createTempDirectory(dest.getParent(),".motion-");
        Path staged=tmp.resolve("inputs"), packed=tmp.resolve("archive"), item=staged.resolve(Integer.toString(entry));
        try {
            Files.createDirectory(staged);
            Files.write(item,changed);
            GARC original=new GARC(source.toFile());
            original.prepareRepack(staged.toFile(),f->true,null,packed.toFile());
            GARC check=new GARC(packed.toFile());
            if(check.readableEntries!=-1 || check.length!=original.length)throw new IOException("Archive table check failed.");
            if(!Arrays.equals(check.getDecompressedEntry(entry),changed) ||
               check.isEntryCompressed(entry)!=original.isEntryCompressed(entry))
                throw new IOException("Reopened trainer entry or compression changed unexpectedly.");
            for(int i=0;i<check.length;i++)if(i!=entry && !Arrays.equals(original.getStoredEntry(i),check.getStoredEntry(i)))
                throw new IOException("Archive check failed at unrelated entry "+i);
            MotionPack output=new MotionPack(check.getDecompressedEntry(entry),kind==Kind.BATTLE);
            GfMotion.Clip clip=GfMotion.read(output.data(0),output.data(slot));
            MotionData decoded=new MotionData(action.name,30,clip.tracks);
            validate(decoded);
            if(decoded.frames!=action.frames)throw new IOException("Reopened animation duration changed.");
            for(String name:rig.names){
                float[][] expected=action.tracks.get(name),found=decoded.tracks.get(name);
                for(int f=0;f<action.frames;f++)for(int c=0;c<9;c++)
                    if(Math.abs(expected[f][c]-found[f][c])>0.0001)
                        throw new IOException("Verification failed at "+name+", frame "+(f+1)+".");
            }
            if(!Arrays.equals(identity,hash(source)))throw new IOException("Input archive changed while building.");
            Files.move(packed,dest);
            return new Result(dest,decoded,motion.length);
        } finally {
            Files.deleteIfExists(item); Files.deleteIfExists(staged); Files.deleteIfExists(packed); Files.deleteIfExists(tmp);
        }
    }
}
