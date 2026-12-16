package ctrmap.formats.scripts;

import ctrmap.formats.codepatch.ZoneLimitPatch;
import ctrmap.formats.text.GFMessageFile;
import ctrmap.formats.zone.Zone;
import ctrmap.formats.zone.ZoneEntities;
import ctrmap.scripts.GfHash;
import java.util.*;
import static ctrmap.formats.scripts.PawnInstruction.Commands.*;

/**
 * Structured event commands lowered to the ORAS field VM. Each edit adds a fresh
 * dispatch case, so a second NPC sharing the original keeps its own behavior.
 * The reverse reader accepts complete supported cases only, never partial matches.
 */
public final class EventSequence {
    private EventSequence() {}

    public enum Op {
        MESSAGE("Show text"), ITEM("Give item"), BP("Give Battle Points"),
        FLAG("Change flag"), VARIABLE("Set variable"), IF_FLAG("If flag"),
        IF_VARIABLE("If variable equals"), BATTLE("If trainer battle won"),
        ELSE("Else"), END("End branch");

        final String label;
        Op(String label){this.label=label;}
        public boolean branch(){return this==IF_FLAG||this==IF_VARIABLE||this==BATTLE;}
        @Override public String toString(){return label;}
    }

    /** One command. A flag's second argument is zero for off and one for on. */
    public static final class Step {
        public final Op op;
        public final int id,value;
        public final String text;
        public Step(Op op,int id,int value,String text){
            this.op=Objects.requireNonNull(op);
            this.id=id;
            this.value=value;
            this.text=text==null?"":GFMessageFile.escapeTyped(text);
        }
        public static Step message(String text){return new Step(Op.MESSAGE,0,0,text);}
        public static Step bp(int points){return new Step(Op.BP,points,0,null);}
        @Override public String toString(){
            switch(op){
                case MESSAGE:return "Show text   “"+text+"”";
                case ITEM:return "Give item   #"+id+"   × "+value;
                case BP:return "Give "+id+" BP";
                case FLAG:return "Set flag "+id+" "+(value==1?"ON":"OFF");
                case VARIABLE:return "Set variable "+hex(id)+" to "+value;
                case IF_FLAG:return "If flag "+id+" is "+(value==1?"ON":"OFF");
                case IF_VARIABLE:return "If variable "+hex(id)+" = "+value;
                case BATTLE:return "Battle trainer #"+id+"   •   On win";
                default:return op.label;
            }
        }
        private String hex(int i){return String.format("0x%04X",i);}
    }

    private static void require(boolean valid,String msg){
        if(!valid)throw new IllegalArgumentException(msg);
    }
    private static void range(int id,int min,int max,String field){
        require(id>=min&&id<=max,field+" must be "+min+"–"+max+".");
    }

    /** Returns the new story text to append, in command order, or fails before any edit. */
    public static List<String> validate(List<Step> commands){
        require(commands!=null&&!commands.isEmpty(),"Add an event command first.");
        require(commands.size()<=256,"An event may contain up to 256 commands.");
        List<String> lines=new ArrayList<>();
        Deque<Integer> open=new ArrayDeque<>();
        for(int i=0;i<commands.size();i++){
            Step c=commands.get(i);
            try{
                if(c.op.branch()){
                    require(open.size()<12,"At most 12 nested branches are supported.");
                    open.push(i+1);
                }
                switch(c.op){
                    case MESSAGE:
                        require(!c.text.trim().isEmpty(),"Enter text to show.");
                        require(c.text.length()<4096,"Split the text into smaller messages.");
                        GFMessageFile.write(Collections.singletonList(c.text));
                        lines.add(c.text);
                        break;
                    case ITEM:
                        range(c.id,1,NpcTemplates.ITEM_ID_MAX,"Item number");
                        range(c.value,1,99,"Quantity");
                        break;
                    case BP:range(c.id,1,9999,"Battle Points");break;
                    case FLAG: case IF_FLAG:
                        range(c.id,1,3080,"Event flag"); // highest measured retail ORAS constant
                        range(c.value,0,1,"Flag state");
                        break;
                    case VARIABLE: case IF_VARIABLE:
                        range(c.id,GauntletScriptWizard.SAVE_WORK_FIRST,GauntletScriptWizard.SAVE_WORK_LAST,"Save variable");
                        range(c.value,0,32767,"Value");
                        break;
                    case BATTLE:range(c.id,1,NpcTemplates.TRAINER_ID_MAX,"Trainer number");break;
                    case ELSE:
                        require(!open.isEmpty()&&open.peek()>0,"Else needs an open branch without an Else.");
                        require(i>open.peek(),"Add a command before Else.");
                        open.pop();open.push(-i-1);
                        break;
                    case END:
                        require(!open.isEmpty(),"End branch needs an open condition.");
                        require(i>Math.abs(open.peek()),"Add a command before End branch.");
                        open.pop();
                        break;
                    default:throw new IllegalArgumentException("Unknown command.");
                }
            }catch(RuntimeException ex){
                throw new IllegalArgumentException("Command "+(i+1)+" • "+ctrmap.util.Bytes.reason(ex),ex);
            }
        }
        if(!open.isEmpty())throw new IllegalArgumentException("Add End branch for command "+Math.abs(open.peek())+".");
        return lines;
    }

    private static boolean owns(List<?> entities,Object selected){
        for(Object entity:entities)if(entity==selected)return true;
        return false;
    }
    public static int scriptId(Object target){
        if(target instanceof ZoneEntities.NPC)return ((ZoneEntities.NPC)target).script;
        if(target instanceof ZoneEntities.Trigger)return ((ZoneEntities.Trigger)target).script;
        if(target instanceof ZoneEntities.Prop)return ((ZoneEntities.Prop)target).script;
        throw new IllegalArgumentException("Choose a person, object or trigger.");
    }

    /** Compile on a private copy, prove the new case decodes, then store and bind to one event. */
    public static int install(Zone zone,int zoneId,Object target,List<Step> commands,
           GFMessageFile story,GFLPawnScript donor,ZoneScriptEdit.Store store){
        NpcTemplates.measuredOn(zone==null?null:zone.game());
        return install(zone,zoneId,target,commands,story,donor,null,store);
    }

    /** The optional second donor supplies item delivery on a map that lacks it. */
    public static int install(Zone zone,int zoneId,Object target,List<Step> commands,
           GFMessageFile story,GFLPawnScript donor,GFLPawnScript itemDonor,ZoneScriptEdit.Store store){
        require(zone!=null&&zone.s!=null&&zone.entities!=null,"Open a map with a field script.");
        NpcTemplates.measuredOn(zone.game());
        range(zoneId,0,ZoneLimitPatch.BASE_ZONES+ZoneLimitPatch.MAX_NEW_ZONES-1,"Scriptable ORAS map ID");
        ZoneEntities e=zone.entities;
        require(target!=null&&(owns(e.npcs,target)||owns(e.furniture,target)||owns(e.triggers1,target)
                ||owns(e.triggers2,target)),"This event is no longer on the open map.");
        List<String> lines=validate(commands);
        for(Step step:commands)if(step.op==Op.BP){
            require(FacilityScriptWizard.supportsBattlePoints(zoneId,zone),FacilityScriptWizard.BP_UNAVAILABLE);
            break;
        }
        ZoneScriptEdit edit=new ZoneScriptEdit(zone,"the event sequence");
        for(Step step:commands)if(step.op==Op.ITEM&&itemDonor!=null){
            edit.injectGiveWrapperFrom(itemDonor);
            break;
        }
        if(!lines.isEmpty()){
            require(story!=null&&store!=null,"Load this map's story text before adding dialogue.");
            require(story.getLineCount()+lines.size()<=32768,"The new story line number is too large.");
            edit.withText(story,zone.header.textID,lines);
            if(donor!=null)edit.injectMsgWrapperFrom(donor);
        }
        int caseId=edit.apply((measured,work,first)->{
            int id=compile(measured,work,commands,first);
            GFLPawnScript fresh=new GFLPawnScript(work.getScriptBytes());
            fresh.decompressThis();
            GFMessageFile text=null;
            if(!lines.isEmpty()){
                text=new GFMessageFile(story.write());
                for(String s:lines)text.addLine(s);
                text=new GFMessageFile(text.write());
            }
            List<Step> check=read(fresh,id,text);
            if(check==null||check.size()!=commands.size()||!fresh.whyNotRenumberable().isEmpty())
                throw new IllegalStateException("The compiled event could not be verified.");
            for(int i=0;i<check.size();i++){
                Step a=check.get(i),b=commands.get(i);
                if(a.op!=b.op||a.id!=b.id||a.value!=b.value||!a.text.equals(b.text))
                    throw new IllegalStateException("Command "+(i+1)+" changed during compilation. Check the text and arguments.");
            }
            return id;
        },store);
        if(target instanceof ZoneEntities.NPC)((ZoneEntities.NPC)target).script=caseId;
        else if(target instanceof ZoneEntities.Trigger)((ZoneEntities.Trigger)target).script=caseId;
        else ((ZoneEntities.Prop)target).script=caseId;
        e.modified=true;
        return caseId;
    }

    private static void call(PawnEmitter out,GFLPawnScript script,String name,int bytes){
        out.sysreq(PawnEmitter.findOrAddNative(script,GfHash.hashForName(name)),bytes);
    }
    private static void push(PawnEmitter out,int... values){
        for(int i:values)out.ins(PUSH_P_C,i);
    }
    private static void target(PawnInstruction j,int ptr){
        j.argumentCells[0]=ptr-j.pointer;
        j.updateDisassembly();
    }

    static int compile(NpcTemplates.Measured measured,GFLPawnScript work,List<Step> commands,int first){
        NpcTemplates.asked(measured);
        work.decompressThis();
        PawnEmitter out=new PawnEmitter(work);
        out.ins(PROC,0);
        Deque<PawnInstruction> branches=new ArrayDeque<>();
        PawnInstruction msg=null,item=null;
        for(Step c:commands){
            switch(c.op){
                case MESSAGE:
                    if(msg==null)msg=ZoneScriptAnalyzer.findMsgWrapper(work);
                    require(msg!=null,"No compatible message routine is available.");
                    push(out,-1,1,first++,12);
                    out.call(msg);
                    break;
                case ITEM:
                    if(item==null)item=ZoneScriptAnalyzer.findGiveWrapper(work);
                    require(item!=null,"No compatible give-item routine is available.");
                    push(out,NpcTemplates.GIVE_MODE,c.value,c.id,NpcTemplates.GIVE_ARG_BYTES);
                    out.call(item);
                    break;
                case BP:
                    call(out,work,"PlayerGetBP",0);
                    out.ins(CONST_ALT,c.id);out.ins(ADD,0);out.ins(PUSH_PRI,0);
                    call(out,work,"PlayerSetBP",4);
                    break;
                case FLAG:
                    push(out,c.id);call(out,work,c.value==1?"FlagSet":"FlagReset",4);
                    break;
                case VARIABLE:
                    push(out,c.value,c.id);call(out,work,"WorkSet",8);
                    break;
                case IF_FLAG:
                    push(out,c.id);call(out,work,"FlagGet",4);
                    branches.push(out.ins(c.value==1?JZER:JNZ,0));
                    break;
                case IF_VARIABLE:
                    push(out,c.id);call(out,work,"WorkGet",4);out.ins(EQ_C_PRI,c.value);
                    branches.push(out.ins(JZER,0));
                    break;
                case BATTLE:
                    // ORAS trainer battle and result buffer, as in GauntletScriptWizard.
                    push(out,0,0,0,0,0,c.id,0);call(out,work,"_CallTrainerBattleCore",28);
                    out.ins(STACK_P,-32);out.ins(ZERO_PRI,0);out.ins(ADDR_ALT,-32);
                    out.ins(FILL,32);out.ins(PUSH_P_ADR,-32);call(out,work,"_BattleGetResult",4);
                    out.ins(ADDR_P_PRI,-32);out.ins(LOAD_I,0);out.ins(STACK_P,32);
                    branches.push(out.ins(JZER,0));
                    break;
                case ELSE:
                    PawnInstruction skip=out.ins(JUMP,0);
                    target(branches.pop(),out.ptr);branches.push(skip);
                    break;
                case END:target(branches.pop(),out.ptr);break;
                default:throw new IllegalArgumentException();
            }
        }
        out.ins(ZERO_PRI,0);out.ins(RETN,0);
        return TalkerScriptWizard.installCase(measured,work,out.body);
    }

    /** Decode supported linear wrappers and structured forward branches. Null means keep the raw script. */
    public static List<Step> read(GFLPawnScript script,int caseId,GFMessageFile story){
        if(script==null||caseId<0||caseId>=TalkerScriptWizard.ENGINE_RESERVED_MIN)return null;
        try{
            script.decompressThis();
            PawnInstruction sub=ZoneScriptAnalyzer.findCaseSubEntry(script,caseId);
            if(sub==null)return null;
            Reader r=new Reader(script,story,script.instructions.indexOf(sub));
            return r.sequence();
        }catch(IllegalArgumentException|IndexOutOfBoundsException|IllegalStateException unsupported){
            return null;
        }
    }

    private static final class Reader {
        final GFLPawnScript s;
        final GFMessageFile text;
        final Deque<Integer> ends=new ArrayDeque<>();
        int i;

        Reader(GFLPawnScript script,GFMessageFile story,int pos){s=script;text=story;i=pos;}
        PawnInstruction here(){return s.instructions.get(i);}
        boolean at(PawnInstruction.Commands cmd){return here().getCommand()==cmd.ordinal();}
        void need(boolean b){if(!b)throw new IllegalArgumentException("Unsupported command sequence.");}
        PawnInstruction take(PawnInstruction.Commands cmd){need(at(cmd));return s.instructions.get(i++);}
        void take(PawnInstruction.Commands cmd,int arg){need(take(cmd).argumentCells[0]==arg);}
        boolean push(){return at(PUSH_P_C)||at(PUSH_C);}
        int pop(){need(push());return s.instructions.get(i++).argumentCells[0];}
        int jump(PawnInstruction.Commands cmd){
            PawnInstruction j=take(cmd);
            int ptr=j.pointer+j.argumentCells[0];
            need(ptr>j.pointer&&ptr<=s.instructions.get(s.instructions.size()-1).pointer);
            return ptr;
        }
        String nativeCall(int bytes){
            PawnInstruction call=take(SYSREQ_N);
            need(call.argumentCells[1]==bytes);
            return GfHash.nameForHash(s.natives.get(call.argumentCells[0]).data[1]);
        }

        List<Step> sequence(){
            List<Step> out=new ArrayList<>();
            take(PROC);
            while(out.size()<=256){
                if(!ends.isEmpty()){
                    need(here().pointer<=ends.peek());
                    if(here().pointer==ends.peek()){
                        ends.pop();out.add(new Step(Op.END,0,0,null));
                        continue;
                    }
                }
                if(at(ZERO_PRI)){
                    i++;take(RETN);
                    need(ends.isEmpty());
                    validate(out);
                    return out;
                }
                if(at(JUMP)){
                    int end=jump(JUMP);
                    need(!ends.isEmpty()&&ends.pop()==here().pointer);
                    ends.push(end);
                    out.add(new Step(Op.ELSE,0,0,null));
                }else if(at(SYSREQ_N)){
                    need("PlayerGetBP".equals(nativeCall(0)));
                    out.add(Step.bp(take(CONST_ALT).argumentCells[0]));
                    take(ADD);take(PUSH_PRI);
                    need("PlayerSetBP".equals(nativeCall(4)));
                }else out.add(action());
            }
            return null;
        }

        Step action(){
            int first=pop();
            if(!push()){
                String name=nativeCall(4);
                if("FlagSet".equals(name)||"FlagReset".equals(name))
                    return new Step(Op.FLAG,first,"FlagSet".equals(name)?1:0,null);
                if("FlagGet".equals(name)){
                    boolean on=at(JZER);
                    ends.push(jump(on?JZER:JNZ));
                    return new Step(Op.IF_FLAG,first,on?1:0,null);
                }
                need("WorkGet".equals(name));
                int value=take(EQ_C_PRI).argumentCells[0];
                ends.push(jump(JZER));
                return new Step(Op.IF_VARIABLE,first,value,null);
            }
            int second=pop();
            if(at(SYSREQ_N)){
                need("WorkSet".equals(nativeCall(8)));
                return new Step(Op.VARIABLE,second,first,null);
            }
            int third=pop(),fourth=pop();
            if(at(CALL)){
                PawnInstruction call=take(CALL);
                PawnInstruction wrapper=s.lookupInstructionByPtr(call.pointer+call.argumentCells[0]);
                need(wrapper!=null);
                if(first==-1){
                    need(second==1&&fourth==12&&wrapper==ZoneScriptAnalyzer.findMsgWrapper(s));
                    need(text!=null&&third>=0&&third<text.getLineCount());
                    return Step.message(text.getLine(third));
                }
                need(first==NpcTemplates.GIVE_MODE&&fourth==NpcTemplates.GIVE_ARG_BYTES
                        &&ZoneScriptAnalyzer.isGiveWrapperEntry(s,wrapper));
                return new Step(Op.ITEM,third,second,null);
            }
            need(first==0&&second==0&&third==0&&fourth==0&&pop()==0);
            int trainer=pop();
            need(pop()==0&&"_CallTrainerBattleCore".equals(nativeCall(28)));
            take(STACK_P,-32);take(ZERO_PRI);take(ADDR_ALT,-32);take(FILL,32);
            take(PUSH_P_ADR,-32);need("_BattleGetResult".equals(nativeCall(4)));
            take(ADDR_P_PRI,-32);take(LOAD_I);take(STACK_P,32);
            ends.push(jump(JZER));
            return new Step(Op.BATTLE,trainer,0,null);
        }
    }
}
