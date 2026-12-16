package ctrmap.formats.scripts;

import ctrmap.formats.GameFiles;

/**
 * Reuses the ORAS bag check, item delivery, fanfare and inventory messages from the
 * user's game. The three-argument routine in 110 retail maps has the same 15-subroutine
 * closure once calls and native indices are normalized. It uses only local stack
 * slots and constants, so no data segment needs to be transplanted.
 */
public final class GiveWrapperInjector {
    private GiveWrapperInjector(){}

    private static final PawnClosure.Spec<PawnClosure.Donor> SPEC =
        new PawnClosure.Spec<PawnClosure.Donor>("give-item routine","item wrapper","item routine",
            new int[]{47,24,11,39,74,82,8,25,34,20,24,17,48,7,32},2,0xdbe69ca8L){
            @Override protected PawnInstruction find(GFLPawnScript script){
                return ZoneScriptAnalyzer.findGiveWrapper(script);
            }
            @Override protected PawnClosure.Donor newDonor(){return new PawnClosure.Donor();}
        };

    public static GFLPawnScript donorFrom(GameFiles game){
        return PawnClosure.pickDonor(SPEC,PawnClosure.zoneScripts(game),PawnClosure.zoneCount(game));
    }

    static void inject(NpcTemplates.Measured measured,GFLPawnScript work,GFLPawnScript donor){
        NpcTemplates.asked(measured);
        PawnClosure.inject(SPEC,work,donor);
        // Independently parse and revalidate the transplanted routine, including all its callees.
        PawnClosure.buildDonor(SPEC,new GFLPawnScript(work.getScriptBytes()));
    }
}
