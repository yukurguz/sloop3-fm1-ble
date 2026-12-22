// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbRequest;
import android.os.Build;
import android.os.SystemClock;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Optional FM-1 vendor input only. Never detaches the USB Audio/MIDI drivers,
 * changes USB configuration, or substitutes a phone microphone. */
final class StemRecorder implements CaptureSource {
    private final Context context;
    private final boolean wet,lossless;
    private volatile boolean stopped;
    private volatile StemProtocol protocol;
    private boolean running;

    StemRecorder(Context context){this(context,false);}
    StemRecorder(Context context,boolean wet){this(context,wet,false);}
    StemRecorder(Context context,boolean wet,boolean lossless){
        if(lossless && !wet)throw new IllegalArgumentException("Lossless capture requires both returns.");
        this.context=context.getApplicationContext();
        this.wet=wet;this.lossless=lossless;
    }
    int bpm(){return protocol==null?0:protocol.bpm();}
    String[] instruments(){return protocol==null?new String[0]:protocol.instruments();}

    static String availability(Context context){return availability(context,false);}
    static String availability(Context context,boolean wet){return availability(context,wet,false);}
    static String availability(Context context,boolean wet,boolean lossless){
        if(lossless && !wet)return "Для записи без потерь нужны оба возврата эффектов.";
        try{
            find(context.getSystemService(UsbManager.class));
            // All versions share a descriptor. Confirm the selected mode over EP0 only
            // after the user explicitly requests a take and grants access.
            return "";
        }catch(IOException e){return e.getMessage();}
        catch(RuntimeException e){return "Android не разрешил проверить вход USB.";}
    }

    private static final class Port {
        final UsbDevice device;
        final UsbInterface iface;
        final UsbEndpoint endpoint;
        Port(UsbDevice d,UsbInterface i,UsbEndpoint e){device=d;iface=i;endpoint=e;}
    }

    private static Port find(UsbManager manager) throws IOException {
        if(manager==null)throw new IOException("Для пяти дорожек нужен USB Host (OTG).");
        Port found=null;
        boolean fm1=false;
        for(UsbDevice device:manager.getDeviceList().values()){
            if(device.getVendorId()!=0x1209 || device.getProductId()!=0x0001)continue;
            fm1=true;
            for(int i=0;i<device.getInterfaceCount();i++){
                UsbInterface iface=device.getInterface(i);
                if(iface.getId()!=StemProtocol.INTERFACE || iface.getAlternateSetting()!=0 ||
                        iface.getInterfaceClass()!=UsbConstants.USB_CLASS_VENDOR_SPEC ||
                        iface.getInterfaceSubclass()!=0x53 || iface.getInterfaceProtocol()!=1)continue;
                for(int k=0;k<iface.getEndpointCount();k++){
                    UsbEndpoint ep=iface.getEndpoint(k);
                    if(ep.getAddress()!=StemProtocol.ENDPOINT ||
                            ep.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK ||
                            ep.getMaxPacketSize()!=StemProtocol.PACKET)continue;
                    if(found!=null)throw new IOException("Оставьте подключённым только один FM-1.");
                    found=new Port(device,iface,ep);
                }
            }
        }
        if(found==null)throw new IOException(fm1?
                "Нужна прошивка FM-1 с передачей пяти дорожек по USB.":
                "Подключите FM-1 по USB с передачей данных (OTG).");
        return found;
    }

    private void permission(UsbManager manager,UsbDevice device) throws IOException,InterruptedException {
        if(manager.hasPermission(device))return;
        String action=context.getPackageName()+".USB_STEMS."+UUID.randomUUID();
        CountDownLatch answer=new CountDownLatch(1);
        BroadcastReceiver receiver=new BroadcastReceiver(){
            @Override public void onReceive(Context sender,Intent intent){
                if(action.equals(intent.getAction()))answer.countDown();
            }
        };
        IntentFilter filter=new IntentFilter(action);
        if(Build.VERSION.SDK_INT>=33)context.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(receiver,filter);
        PendingIntent reply=null;
        try{
            reply=PendingIntent.getBroadcast(context,0,new Intent(action).setPackage(context.getPackageName()),
                    PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_ONE_SHOT);
            manager.requestPermission(device,reply);
            long deadline=SystemClock.elapsedRealtime()+90000;
            while(!stopped && !answer.await(100,TimeUnit.MILLISECONDS)){
                if(SystemClock.elapsedRealtime()>=deadline)
                    throw new IOException("Истекло время ожидания доступа к USB.");
            }
            // The immutable callback is only a wakeup. Trust the system's
            // current grant for this device, never an incoming intent extra.
            if(!stopped && !manager.hasPermission(device))throw new IOException("Нет разрешения на доступ к FM-1.");
        }finally{
            context.unregisterReceiver(receiver);
            if(reply!=null)reply.cancel();
        }
    }

    @Override public synchronized void start(Sink sink){
        if(running)throw new IllegalStateException("Уже идёт запись.");
        running=true;stopped=false;
        protocol=new StemProtocol(SystemClock::elapsedRealtime,wet,lossless);
        new Thread(()->{
            String error="";
            try{
                capture(sink);
            }catch(InterruptedException e){
                Thread.currentThread().interrupt();
                if(!stopped)error="Запись прервана.";
            }catch(IOException e){
                error=e.getMessage()==null?"Ошибка записи пяти дорожек.":e.getMessage();
            }catch(RuntimeException e){
                error="Не удалось прочитать пять дорожек. Проверьте USB и доступ к FM-1.";
            }finally{
                synchronized(StemRecorder.this){running=false;}
                sink.ended(error);
            }
        },"FM1-USB-stems").start();
    }
    @Override public void stop(){stopped=true;}

    private void capture(Sink sink) throws IOException,InterruptedException {
        if(stopped)return;
        UsbManager manager=context.getSystemService(UsbManager.class);
        Port initial=find(manager);
        permission(manager,initial.device);
        if(stopped)return;
        Port selected=find(manager);
        if(!initial.device.equals(selected.device) || !manager.hasPermission(selected.device))
            throw new IOException("USB-устройство сменилось. Запустите запись заново.");
        UsbDeviceConnection connection=manager.openDevice(selected.device);
        if(connection==null)throw new IOException("Не удалось открыть FM-1 по USB.");
        boolean claimed=false;
        try{
            claimed=connection.claimInterface(selected.iface,false);
            if(!claimed)throw new IOException("USB-вход пяти дорожек занят.");
            try(Bulk usb=new Bulk(connection,selected.endpoint,wet,lossless)){
                protocol.capture(usb,sink,()->stopped);
            }
        }finally{
            try{if(claimed)connection.releaseInterface(selected.iface);}
            finally{connection.close();}
        }
    }

    /** Queue 60–64 KiB of USB requests. No allocations in steady state.
     * A completed buffer stays unqueued until the sink consumes its samples. */
    private static final class Bulk implements StemProtocol.Link,AutoCloseable {
        private final UsbDeviceConnection connection;
        private final UsbEndpoint endpoint;
        private final boolean wet,lossless;
        private final StemProtocol.Controls controls;
        private final UsbRequest[] ring=new UsbRequest[16];
        private UsbRequest complete;
        private int pending;

        Bulk(UsbDeviceConnection connection,UsbEndpoint endpoint,boolean wet,boolean lossless){
            this.connection=connection;this.endpoint=endpoint;
            this.wet=wet;this.lossless=lossless;
            controls=new StemProtocol.Controls((request,command,status)->
                    connection.controlTransfer(0xc1,request,command,StemProtocol.INTERFACE,
                            status,status.length,250),wet,lossless);
        }
        private void queue(UsbRequest req) throws IOException {
            ByteBuffer b=(ByteBuffer)req.getClientData();
            b.clear();
            if(!req.queue(b))throw disconnected();
            pending++;
        }
        @Override public void prepare() throws IOException {
            for(int i=0;i<ring.length;i++){
                UsbRequest req=new UsbRequest();
                if(!req.initialize(connection,endpoint)){
                    req.close();
                    throw disconnected();
                }
                ring[i]=req;
                req.setClientData(ByteBuffer.allocateDirect(wet && !lossless?StemProtocol.WET_BLOCK:StemProtocol.BLOCK));
                queue(req);
            }
        }
        @Override public byte[] control(int command) throws IOException {
            return controls.control(command);
        }
        @Override public ByteBuffer read(int timeoutMs) throws IOException {
            if(complete!=null){queue(complete);complete=null;}
            try{complete=connection.requestWait(timeoutMs);}
            catch(TimeoutException timedOut){return null;}
            if(complete==null)throw disconnected();
            pending--;
            ByteBuffer b=(ByteBuffer)complete.getClientData();
            b.flip();
            return b;
        }
        private static IOException disconnected(){return new IOException("Прервалась связь с FM-1 по USB.");}

        @Override public void close(){
            try{
                for(UsbRequest req:ring)if(req!=null && req!=complete)req.cancel();
                long until=SystemClock.elapsedRealtime()+120;
                while(pending>0 && SystemClock.elapsedRealtime()<until){
                    try{
                        if(connection.requestWait(20)==null)break;
                        pending--;
                    }catch(TimeoutException e){/* bounded drain after cancellation */}
                }
            }finally{
                for(UsbRequest req:ring)if(req!=null)req.close();
            }
        }
    }
}
