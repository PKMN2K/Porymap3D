package ctrmap.tests;

import ctrmap.formats.containers.ZO;
import ctrmap.formats.scripts.*;
import ctrmap.formats.scripts.EventSequence.Op;
import ctrmap.formats.scripts.EventSequence.Step;
import ctrmap.formats.text.GFMessageFile;
import ctrmap.formats.zone.Zone;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.gamedef.GameType;
import ctrmap.humaninterface.ScriptEditor;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import javax.swing.SwingUtilities;
import static ctrmap.formats.scripts.PawnInstruction.Commands.*;
import static ctrmap.tests.PawnRenumberTest.*;

/** A synthetic map and two copies with identical headers, but independent local scripts. No ROM required. */
public final class EventSequenceTest {
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    private static void refuses(Runnable task,String reason){
        try{
            task.run();
        }catch(IllegalArgumentException|IllegalStateException|ZoneScriptEdit.Refused ex){
            check(ex.getMessage().contains(reason),"Unexpected refusal: "+ex);
            return;
        }
        throw new AssertionError("Expected refusal for "+reason);
    }

    /** Real AMX layout with a dispatch, a default, an inline case and minimal wrapper signatures. */
    private static byte[] program(){
        PawnInstruction lookup=ins(SWITCH,0),table=casetbl(),zero=ins(ZERO_PRI,0);
        GFLPawnScript s=script(ins(PROC,0),ins(LOAD_PRI,0),lookup,table,zero,ins(RETN,0),
                ins(PROC,0),ins(EQ_C_PRI,-1),ins(PUSH_C,0x8011),ins(SYSREQ_N,0),ins(RETN,0),
                ins(PROC,0),ins(SYSREQ_N,1),ins(SYSREQ_N,2),ins(RETN,0));
        for(int hash:new int[]{ZoneScriptAnalyzer.MSG_DISPLAY_NATIVE_HASH,
                ZoneScriptAnalyzer.CHECK_ITEM_SPACE_NATIVE_HASH,ZoneScriptAnalyzer.ADD_ITEM_NATIVE_HASH,
                ctrmap.scripts.GfHash.hashForName("PlayerGetBP"),ctrmap.scripts.GfHash.hashForName("PlayerSetBP")})
            s.natives.add(new PawnPrefixEntry(8,PawnPrefixEntry.Type.NATIVE,new int[]{0,hash}));
        aim(lookup,table);
        aimCase(table,zero.pointer,zero.pointer);
        s.setInstructionListeners();
        return s.getScriptBytes();
    }
    private static Zone make(File dir,int index)throws Exception{
        File file=new File(dir,Integer.toString(index));
        byte[] header=new byte[0x38];
        ctrmap.util.LittleEndian.putU16(header,0x18,55); // template 448, with the Battle Point library
        Files.write(file.toPath(),HandedGameTest.container("ZO",header,ZoneWrittenElsewhereTest.noRecords(),program()));
        return new Zone(new ZO(file,ZoneWrittenElsewhereTest.FILES),GameType.ORAS);
    }
    private static Step op(Op op,int id,int value){return new Step(op,id,value,null);}
    private static void equal(List<Step> code,List<Step> result){
        check(result!=null&&code.size()==result.size(),"Wrong sequence length");
        for(int i=0;i<code.size();i++){
            Step a=code.get(i),b=result.get(i);
            check(a.op==b.op&&a.id==b.id&&a.value==b.value&&a.text.equals(b.text),"Unexpected command "+b+" at "+i);
        }
    }

    public static void main(String[] args)throws Exception{
        Step condition=op(Op.IF_FLAG,31,0),otherwise=op(Op.ELSE,0,0),end=op(Op.END,0,0);
        refuses(()->EventSequence.validate(Arrays.asList(condition,end)),"before End");
        refuses(()->EventSequence.validate(Arrays.asList(condition,Step.bp(3))),"End branch");
        refuses(()->EventSequence.validate(Arrays.asList(condition,Step.bp(3),otherwise,otherwise,end)),"Else");
        refuses(()->EventSequence.validate(Arrays.asList(op(Op.VARIABLE,0,7))),"Save variable");
        refuses(()->EventSequence.validate(Arrays.asList(op(Op.ITEM,4,-1))),"Quantity");
        refuses(()->EventSequence.validate(Arrays.asList(Step.message("  "))),"Enter text");

        File dir=Scratch.dir("eventSequence");
        Zone source=make(dir,448),first=make(dir,536),second=make(dir,537);
        ZoneEntities.NPC a=new ZoneEntities.NPC(),b=new ZoneEntities.NPC();
        first.entities.npcs.add(a);
        first.entities.npcs.add(b);
        a.script=b.script=7;
        b.uid=1;
        ZoneEntities.Prop obj=new ZoneEntities.Prop();
        first.entities.furniture.add(obj);
        ZoneEntities.Trigger trigger=new ZoneEntities.Trigger();
        second.entities.triggers2.add(trigger);

        GFMessageFile text=new GFMessageFile(GFMessageFile.write(Arrays.asList("Unchanged")));
        final byte[][] stored={text.write()};
        ZoneScriptEdit.Store save=(id,lines)->stored[0]=lines.write();
        List<Step> code=Arrays.asList(Step.message("Hello!\nWelcome."),condition,
                op(Op.BATTLE,7,0),Step.bp(6),op(Op.FLAG,31,1),otherwise,Step.message("Try again!"),end,
                otherwise,op(Op.ITEM,8,2),end,op(Op.VARIABLE,0x4010,4),
                op(Op.IF_VARIABLE,0x4010,4),op(Op.FLAG,31,0),end);

        byte[] before=first.s.getScriptBytes();
        refuses(()->EventSequence.install(first,536,new ZoneEntities.NPC(),code,text,null,save),"no longer");
        refuses(()->EventSequence.install(first,8,a,code,text,null,save),"Battle Point support");
        first.header.script=0;
        refuses(()->EventSequence.install(first,536,a,code,text,null,save),"Battle Point support");
        first.header.script=55;
        refuses(()->EventSequence.install(first,536,a,code,text,null,(id,msg)->{ throw new IOException("simulated"); }),"simulated");
        check(a.script==7&&!first.entities.modified&&Arrays.equals(before,first.s.getScriptBytes())&&text.getLineCount()==1,
                "A refused edit left a partial assignment");
        String longLine=String.join("",Collections.nCopies(3900,"x"));
        refuses(()->EventSequence.install(first,536,a,Collections.nCopies(5,Step.message(longLine)),text,null,save),
                "Shorten its dialogue");
        check(a.script==7&&!first.entities.modified&&Arrays.equals(before,first.s.getScriptBytes())
                &&text.getLineCount()==1&&Arrays.equals(stored[0],text.write()),"An oversized dialogue was committed");
        int id=EventSequence.install(first,536,a,code,text,null,save);
        check(a.script==id&&b.script==7&&id!=7,"Editing one event changed another event sharing its case");
        int prop=EventSequence.install(first,536,obj,Arrays.asList(Step.bp(8)),null,null,null);
        int other=EventSequence.install(second,537,trigger,Arrays.asList(Step.message("Another map.")),text,null,save);
        check(id==other&&prop!=id,"Case allocation must be independent on each map");
        first.store();
        second.store();

        Zone x=first.reread(),y=second.reread(),z=source.reread();
        check(x.header.script==y.header.script&&x.header.script==z.header.script,"Header script changed");
        check(x.entities.npcs.get(0).script==id&&x.entities.npcs.get(1).script==7&&x.entities.furniture.get(0).script==prop,
                "Map 536 lost its independent assignments");
        check(y.entities.triggers2.get(0).script==other,"Map 537 lost its trigger script");
        check(Arrays.equals(before,z.s.getScriptBytes())&&!Arrays.equals(x.s.getScriptBytes(),y.s.getScriptBytes()),
                "Local scripts were shared or changed the original map");
        GFMessageFile reloaded=new GFMessageFile(stored[0]);
        check(reloaded.getLineCount()==4&&"Unchanged".equals(reloaded.getLine(0)),"Shared story text overwritten");
        equal(code,EventSequence.read(x.s,id,reloaded));
        equal(Arrays.asList(Step.bp(8)),EventSequence.read(x.s,prop,reloaded));
        equal(Arrays.asList(Step.message("Another map.")),EventSequence.read(y.s,id,reloaded));
        check(EventSequence.read(x.s,7,reloaded)==null,"An unsupported script became editable");
        check(ZoneScriptAnalyzer.describeCaseDefect(x.s,id)==null&&ZoneScriptAnalyzer.describeCaseDefect(y.s,id)==null,
                "A case bypasses the dispatcher trampoline");
        int rewritten=EventSequence.install(x,536,x.entities.npcs.get(0),Arrays.asList(Step.bp(9)),null,null,null);
        x.store();
        Zone updated=x.reread();
        check(updated.entities.npcs.get(0).script==rewritten&&rewritten!=id,"Reassignment failed");
        equal(Arrays.asList(Step.bp(9)),EventSequence.read(updated.s,rewritten,reloaded));
        equal(code,EventSequence.read(updated.s,id,reloaded));
        navigator(updated.s,rewritten);
        System.out.println("PASS event scripts, validation, rollback, independent cases in maps 536 and 537, reassignment and raw navigation");
    }

    private static void navigator(GFLPawnScript s,int id)throws Exception{
        final ScriptEditor[] raw=new ScriptEditor[1];
        byte[] before=s.getScriptBytes();
        SwingUtilities.invokeAndWait(()->{
            raw[0]=new ScriptEditor(new RecordingZoneSaver());
            raw[0].withStatus();
            raw[0].loadScript(s);
            check(raw[0].focusCase(id),"Compiled case missing in raw editor");
        });
        SwingUtilities.invokeAndWait(()->{
            check(raw[0].status().startsWith("Local script "+id),"Compiled case not selected");
            check(Arrays.equals(before,s.getScriptBytes()),"The raw editor changed a viewed case");
            check(!raw[0].focusCase(999),"Missing case appeared in the raw editor");
            raw[0].unload();
        });
    }
}
