// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.os.PowerManager;
import android.os.SystemClock;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** PC harness. Build with android/tests/pacing/run.ps1, never launch on Android.
 * Uses the actual LiveService and Protocol, with a deterministic single-thread
 * worker, a synchronous main looper and a recording peer. */
public final class LivePacingTest {
    static final class Task extends FutureTask<Void> implements RunnableScheduledFuture<Void>{
        final Runnable action;long time,repeat,order;
        Task(Runnable r,long time,long repeat,long order){super(r,null);action=r;this.time=time;this.repeat=repeat;this.order=order;}
        public long getDelay(TimeUnit u){return u.convert(time-SystemClock.now,TimeUnit.MILLISECONDS);}
        public boolean isPeriodic(){return repeat!=0;}
        public int compareTo(Delayed d){
            Task t=(Task)d;
            return time==t.time?Long.compare(order,t.order):Long.compare(time,t.time);
        }
    }
    static final class Clock extends AbstractExecutorService implements ScheduledExecutorService {
        final PriorityQueue<Task> q=new PriorityQueue<>();
        long order;
        public ScheduledFuture<?> schedule(Runnable r,long delay,TimeUnit u){return scheduleWithFixedDelay(r,delay,0,u);}
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable r,long delay,long repeat,TimeUnit u){
            Task t=new Task(r,SystemClock.now+u.toMillis(delay),u.toMillis(repeat),order++);q.add(t);return t;
        }
        public void execute(Runnable task){schedule(task,0,TimeUnit.MILLISECONDS);}
        public <V> ScheduledFuture<V> schedule(Callable<V> r,long n,TimeUnit u){throw new AssertionError();}
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable r,long n,long m,TimeUnit u){throw new AssertionError();}
        public void shutdown(){}public List<Runnable> shutdownNow(){throw new AssertionError();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}
        public boolean awaitTermination(long n,TimeUnit u){throw new AssertionError();}
        void step(){
            Task t=q.remove();if(t.isCancelled())return;
            SystemClock.now=Math.max(SystemClock.now,t.time);
            t.action.run();
            if(t.repeat>0 && !t.isCancelled()){t.time=SystemClock.now+t.repeat;t.order=order++;q.add(t);}
        }
        void run(long duration){
            long end=SystemClock.now+duration;
            while(!q.isEmpty() && q.peek().time<end)step();
            SystemClock.now=Math.max(SystemClock.now,end);
        }
    }
    static final class Peer implements Protocol.Wire {
        final int rtt;
        final int[] commands=new int[32];
        long last,maxGap,mixLast,maxMix,trainLast,maxTrain,bytes,count;
        boolean playing,manual,legacy;
        int mixRefusal;
        long edgeTime,edgeDelivered,firstCue;
        byte[] q;
        int edges;
        Peer(int rtt){this.rtt=rtt;}
        public void write(byte[] q){
            check(this.q==null,"overlapping BLE writes");
            int op=q[1]&255;this.q=q;
            long t=SystemClock.now;
            if(last!=0)maxGap=Math.max(maxGap,t-last);
            last=t;commands[op]++;count++;bytes+=q.length;
            if(op==15){if(mixLast!=0)maxMix=Math.max(maxMix,t-mixLast);mixLast=t;}
            if(op==13 && q[2]==2){
                if(trainLast!=0)maxTrain=Math.max(maxTrain,t-trainLast);
                trainLast=t;
                if(firstCue==0 && q[5]==42)firstCue=t;
            }
        }
        public byte[] read(){
            int op=q[1]&255;
            SystemClock.now+=rtt;
            byte[] b=new byte[0];int err=0;
            switch(op){
                case 1: case 14:b=new byte[]{1};break;
                case 2:err=Protocol.BUSY; break;
                case 8: case 9: case 10:break;
                case 11:
                    if(commands[11]>1)SystemClock.now+=140;
                    b=new byte[]{(byte)Math.min(commands[11]-1,4),0,(byte)(commands[11]==6?1:0),1};break;
                case 12:b=new byte[]{1,1,0};break;
                case 18:if(legacy)err=Protocol.INVALID;else b=new byte[]{1,0,34,0};break;
                case 15:
                    if(mixRefusal!=0){err=mixRefusal;break;}
                    b=new byte[17];b[4]=(byte)(0xf8|(playing?1:0));b[2]=112;
                    if(manual){b[5]=7;b[12]=80;manual=false;edgeDelivered=SystemClock.now;}
                    break;
                case 13:
                    switch(q[2]){
                        case 0:b=new byte[]{1,27,4};break;
                        case 1:b=new byte[11];b[0]=(byte)128;b[9]=53;break;
                        case 2:
                            int ack=Protocol.u16(q,3);
                            int n=Math.min(4,edges-ack);
                            b=new byte[5+3*n];b[0]=(byte)n;Protocol.put(b,1,ack,2);
                            for(int i=0;i<n;i++){
                                b[5+3*i]=(byte)((ack+i)%8 | (ack+i<8?128:0));
                                Protocol.put(b,6+3*i,(int)edgeTime+ack+i,2);
                            }break;
                        case 3:break;
                        default:throw new AssertionError("bad train subcommand");
                    }
                    if(b.length>=5) Protocol.put(b,3,(int)SystemClock.now,2);
                    break;
                default:throw new AssertionError("unexpected op "+op);
            }
            byte[] reply=new byte[3+b.length];reply[0]=q[0];reply[1]=q[1];reply[2]=(byte)err;
            System.arraycopy(b,0,reply,3,b.length);bytes+=reply.length;q=null;return reply;
        }
        void reset(){
            Arrays.fill(commands,0);count=bytes=maxGap=mixLast=maxMix=trainLast=maxTrain=0;
            last=SystemClock.now;
        }
    }
    static void set(Object o,String field,Object v)throws Exception{
        Field f=o.getClass().getDeclaredField(field);f.setAccessible(true);f.set(o,v);
    }
    static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    static final boolean old=Boolean.getBoolean("baseline");
    final Clock worker=new Clock();
    final Peer peer;
    final Protocol link;
    final LiveService service=new LiveService();
    final Consumer<byte[]> visual=b->{};
    LivePacingTest(String mode,int rtt)throws Exception{
        SystemClock.now=100000;
        peer=new Peer(rtt);peer.legacy=mode.equals("legacy");
        set(service,"worker",worker);
        link=new Protocol(peer);
        set(service,"link",link);set(service,"awake",PowerManager.WakeLock.class.getConstructor().newInstance());
        if(mode.startsWith("lesson") || mode.equals("local")){
            if(old)service.mixListen(visual);
            else LiveService.class.getDeclaredMethod("mixListenTraining",Consumer.class).invoke(service,visual);
        }else if(!mode.equals("hidden")){
            service.listen(refresh->{});
            service.mixListen(visual);
        }
        service.auth("123456");worker.step();
        check(service.ready && service.live,"failed authentication");
        peer.reset();
    }
    static void run(String mode,int rtt)throws Exception{
        LivePacingTest a=new LivePacingTest(mode,rtt);Peer p=a.peer;Clock c=a.worker;
        p.playing=mode.equals("playing") || mode.equals("lesson-playing");
        if(mode.startsWith("lesson")){
            check(a.service.trainStart(new TrainerLink.Listener(){
                public void onFrame(TrainerLink.Frame f){if(f.snapshot)a.service.trainCue(42,0,4,8,0);}
                public void onEnd(String why){throw new AssertionError(why);}
            }),"lesson unavailable");
        }
        c.run(120000);
        check(p.maxGap<45000 && SystemClock.now-p.last<45000,"lease expired");
        if(!old){
            if(mode.equals("hidden") || mode.equals("local"))check(p.commands[15]==0,"mix in background");
            if(mode.equals("idle"))check(p.maxMix<260 && p.commands[15]<800,"missed peak window");
            if(mode.equals("playing"))check(p.maxMix<=70+2L*rtt,"active animation stutter");
            if(mode.startsWith("lesson")){
                check(p.commands[12]==0 && p.commands[18]==0,"extra heartbeat in lesson");
                check(p.maxTrain<=25+2L*rtt && p.maxMix<260,"starved lesson or meter");
            }
        }
        System.out.printf(Locale.ROOT,"%s,%s,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",old?"old":"new",mode,rtt,
                p.count,p.bytes,p.commands[15],p.commands[13],p.commands[12],p.commands[18],p.maxGap,p.maxMix,p.maxTrain);
    }
    static void fallbacks()throws Exception{
        Method hint=Radio.class.getDeclaredMethod("preferFast",int.class,long.class);
        for(int op:new int[]{3,5,11,12,13,14,15,16,18}){
            check((boolean)hint.invoke(null,op,200L),"slowed active wire");
            check((boolean)hint.invoke(null,op,10000L)==(op!=12 && op!=18),"idle priority");
        }
        LivePacingTest legacy=new LivePacingTest("legacy",15);
        Peer p=legacy.peer;
        p.mixRefusal=Protocol.INVALID;
        legacy.worker.run(120000);
        check(p.commands[15]==1 && p.commands[12]==5 && p.maxGap<45000,"unsupported meter");
        LivePacingTest refused=new LivePacingTest("legacy",15);
        p=refused.peer;
        p.mixRefusal=Protocol.BUSY;
        refused.worker.run(30000);
        check(p.commands[15]<=60 && p.commands[12]==1,"busy backoff");
        p.mixRefusal=0;p.playing=true;p.reset();refused.worker.run(5000);
        check(p.commands[15]>=50 && p.commands[12]==0,"failed to resume");
        System.err.println("PASS idle priority hints, unsupported mixer, busy backoff & recovery");
    }
    static void session()throws Exception{
        LivePacingTest hidden=new LivePacingTest("hidden",55);
        hidden.worker.run(7200000);
        check(hidden.peer.count==hidden.peer.commands[12] && hidden.peer.count>=358 &&
                hidden.peer.maxGap<=20100,"background session");
        LivePacingTest panel=new LivePacingTest("idle",15);
        panel.service.busy=true;
        List<Integer> seen=new ArrayList<>();
        int result=panel.link.browse(new String[]{"A","B","C","D","E"},0,()->false,seen::add);
        check(seen.equals(Arrays.asList(0,1,2,3,4)) && result==4,"FM-1 panel changes");
        Peer p=panel.peer;
        check(p.commands[11]==6 && p.commands[8]==1 && p.commands[15]>=1 &&
                p.commands[15]<=3,"meter crowded panel");
        p.reset();
        for(int i=0;i<150;i++){SystemClock.now+=200;panel.link.status();}
        check(p.commands[12]==150 && p.commands[15]==75 && p.maxMix<696,"approval handoff");
        System.err.printf("PASS two hours hidden (%d leases), five panel selections, PLAY, 150 polls, 75 mixer reads%n",hidden.peer.count);
    }
    static void lifecycle(int rtt)throws Exception{
        LivePacingTest a=new LivePacingTest("idle",rtt);Clock c=a.worker;Peer p=a.peer;
        c.run(5000);
        p.manual=true;p.edgeTime=SystemClock.now;c.run(500);
        check(p.edgeDelivered>0 && p.edgeDelivered-p.edgeTime<=165+2L*rtt,"manual peak");
        a.service.mixUnlisten(a.visual);p.reset();c.run(50000);
        check(p.commands[15]==0,"orphaned mix timer");
        for(int i=0;i<100;i++){
            int bound=i;
            a.service.mixListen(b->check(bound==99,"stale subscription"));
        }
        a.service.mixUnlisten(a.visual);
        p.playing=true;c.run(5000);
        check(p.commands[15]>0 && p.commands[15]<=5000/(70+rtt)+1,"duplicates or stale detach");
        LivePacingTest b=new LivePacingTest("local",rtt);
        int[] received={0};long[] first={0},issued={0};
        check(b.service.trainStart(new TrainerLink.Listener(){
            public void onFrame(TrainerLink.Frame f){
                if(f.snapshot){issued[0]=SystemClock.now;b.service.trainCue(42,0,4,8,0);}
                for(TrainerLink.Edge e:f.edges){
                    if(first[0]==0)first[0]=SystemClock.now;
                    check(e.seq==received[0] && e.when==((int)(b.peer.edgeTime+received[0])&65535),"edge order/time");
                    received[0]++;
                }
            }
            public void onEnd(String why){}
        }),"no lesson");
        b.worker.run(3000);b.peer.edgeTime=SystemClock.now;b.peer.edges=16;
        b.worker.run(1000);
        check(received[0]==16,"dropped chord");
        check(b.peer.firstCue-issued[0]<=25,"late initial cue");
        check(first[0]-b.peer.edgeTime<=25+2L*rtt,"late press");
        b.service.trainEnd();b.worker.run(200);
        check(!b.service.training && !b.service.busy,"lesson not ended");
        b.peer.reset(); b.worker.run(60000);
        check(b.peer.commands[15]==0 && b.peer.commands[13]==0,"leaked lesson");
        System.err.printf("PASS rtt=%d cue=%d edge=%d all 16 edges, ACK, 100 rebinds, idle manual=%d ms%n",
                rtt,b.peer.firstCue-issued[0],first[0]-b.peer.edgeTime,p.edgeDelivered-p.edgeTime);
    }
    public static void main(String[] args)throws Exception{
        System.out.println("version,mode,rtt_ms,requests,wire_bytes,mix,train,status,set,max_gap,max_mix,max_train");
        for(int rtt:new int[]{5,15,30,55})for(String mode:new String[]{"hidden","local","idle","playing","legacy","lesson-idle","lesson-playing"})
            run(mode,rtt);
        if(!old){
            for(int rtt:new int[]{5,15,30,55})lifecycle(rtt);
            fallbacks();
            session();
        }
    }
}
