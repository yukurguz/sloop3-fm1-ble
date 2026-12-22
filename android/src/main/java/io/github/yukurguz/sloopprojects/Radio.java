// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.Build;
import android.os.ParcelUuid;
import android.os.SystemClock;
import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** All operations run serially on the worker. Callbacks only deliver completion. */
@SuppressLint("MissingPermission")
final class Radio extends BluetoothGattCallback implements Protocol.Wire,Protocol.Audio {
    static final UUID SERVICE=UUID.fromString("fa13e001-2a54-49d6-91c7-8c11aa35f458");
    static final UUID IO=UUID.fromString("fa13e002-2a54-49d6-91c7-8c11aa35f458");
    static final UUID AUDIO=UUID.fromString("fa13e003-2a54-49d6-91c7-8c11aa35f458");
    private static final UUID CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int MIN_MTU=119;
    private final Runnable lost;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final ArrayBlockingQueue<Object> events=new ArrayBlockingQueue<>(8);
    private volatile BluetoothGatt client;
    private BluetoothGattCharacteristic data,audio;
    private volatile Consumer<byte[]> receiver;
    private volatile int mtu=23;
    private final AtomicBoolean waitingMtu=new AtomicBoolean(),waitingCccd=new AtomicBoolean();
    private static final Object MTU_DONE=new Object(),CCC_OK=new Object(),CCC_FAILED=new Object();
    private final AtomicBoolean notifiedLost=new AtomicBoolean();
    private volatile boolean linked;
    private boolean fast;
    private long lastCommand,retryHint;
    private static final Object CONNECTED=new Object(), DISCOVERED=new Object(), WRITTEN=new Object();

    Radio(Runnable lost){this.lost=lost;}
    private void fail(String msg){events.offer(new IOException(msg));}
    private Object next(int seconds) throws Exception {
        Object e=events.poll(seconds,TimeUnit.SECONDS);
        if(e instanceof IOException)throw (IOException)e;
        Protocol.check(!closed.get(),"Соединение закрыто.");
        Protocol.check(e!=null,"Нет ответа. Проверь режим LIVE или PHONE на FM-1.");
        return e;
    }
    private void waitFor(Object token,int seconds) throws Exception {
        Protocol.check(next(seconds)==token,"Нарушена очерёдность Bluetooth. Подключись снова.");
    }
    void connect(Context context) throws Exception {
        BluetoothManager manager=context.getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter=manager==null?null:manager.getAdapter();
        Protocol.check(adapter!=null && adapter.isEnabled(),"Включи Bluetooth и попробуй снова.");
        BluetoothLeScanner scanner=adapter.getBluetoothLeScanner();
        Protocol.check(scanner!=null,"Сканирование Bluetooth недоступно.");
        AtomicBoolean accepted=new AtomicBoolean();
        ScanCallback cb=new ScanCallback(){
            @Override public void onScanResult(int type,ScanResult result){
                if(!closed.get() && accepted.compareAndSet(false,true))events.offer(result.getDevice());
            }
            @Override public void onScanFailed(int code){fail("Ошибка поиска Bluetooth "+code+". Попробуй через 30 секунд.");}
        };
        ScanFilter filter=new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build();
        ScanSettings settings=new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        BluetoothDevice device;
        scanner.startScan(Collections.singletonList(filter),settings,cb);
        try{
            Object found=next(16);
            Protocol.check(found instanceof BluetoothDevice,"Не найден FM-1.");
            device=(BluetoothDevice)found;
        }finally{scanner.stopScan(cb);}
        synchronized(this){
            Protocol.check(!closed.get(),"Поиск отменён.");
            client=device.connectGatt(context,false,this,BluetoothDevice.TRANSPORT_LE);
            Protocol.check(client!=null,"Не удаётся подключиться.");
        }
        waitFor(CONNECTED,14);
        Protocol.check(client.discoverServices(),"Нет ответа от сервиса FM-1.");
        waitFor(DISCOVERED,10);
        BluetoothGattService s=client.getService(SERVICE);
        data=s==null?null:s.getCharacteristic(IO);
        int flags=BluetoothGattCharacteristic.PROPERTY_READ|BluetoothGattCharacteristic.PROPERTY_WRITE;
        Protocol.check(data!=null && (data.getProperties()&flags)==flags,"На устройстве нет сервиса S3 Projects.");
        BluetoothGattCharacteristic a=s.getCharacteristic(AUDIO);
        if(a!=null && (a.getProperties()&BluetoothGattCharacteristic.PROPERTY_NOTIFY)!=0 &&
                a.getDescriptor(CCCD)!=null)audio=a;
        linked=true;
        Protocol.check(!notifiedLost.get() && !closed.get(),"Соединение прервано.");
        lastCommand=SystemClock.elapsedRealtime();
        fast=client.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        if(!fast)retryHint=lastCommand+5000;
    }

    // Hints only. The central may reject the request or retain its interval.
    // An isolated status or SET query is an idle lease. During approval/bar
    // polling the same op follows other commands closely and stays responsive.
    static boolean preferFast(int op,long gap){
        return (op!=12 && op!=18) || gap<8000;
    }
    private void priority(int op){
        long now=SystemClock.elapsedRealtime();
        boolean desired=preferFast(op,now-lastCommand);
        lastCommand=now;
        if(desired==fast || now<retryHint)return;
        if(client.requestConnectionPriority(desired?BluetoothGatt.CONNECTION_PRIORITY_HIGH:
                BluetoothGatt.CONNECTION_PRIORITY_BALANCED))fast=desired;
        else retryHint=now+5000; // never retry a rejected hint for every project packet
    }

    @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){
        if(closed.get())return;
        if(status==BluetoothGatt.GATT_SUCCESS && state==BluetoothProfile.STATE_CONNECTED){
            events.offer(CONNECTED);
        } else if((state==BluetoothProfile.STATE_DISCONNECTED || status!=0) && notifiedLost.compareAndSet(false,true)) {
            fail("Связь с FM-1 потеряна. Дождись завершения записи на его экране.");
            if(linked)lost.run();
        }
    }
    @Override public void onServicesDiscovered(BluetoothGatt g,int status){
        if(closed.get() || g!=client)return;
        if(status==0)events.offer(DISCOVERED); else fail("Сервис FM-1 не отвечает.");
    }
    @Override public boolean audioPresent(){return audio!=null;}
    @Override public void onMtuChanged(BluetoothGatt g,int value,int status){
        if(closed.get() || g!=client)return;
        if(status==BluetoothGatt.GATT_SUCCESS)mtu=value;
        // Android may change the MTU without a pending app request.
        if(waitingMtu.getAndSet(false))events.offer(MTU_DONE);
    }
    @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){
        if(closed.get() || g!=client || !CCCD.equals(d.getUuid()) ||
                !AUDIO.equals(d.getCharacteristic().getUuid()) || !waitingCccd.getAndSet(false))return;
        events.offer(status==BluetoothGatt.GATT_SUCCESS?CCC_OK:CCC_FAILED);
    }
    @SuppressWarnings("deprecation")
    private boolean cccd(boolean enable)throws Exception{
        BluetoothGattDescriptor d=audio.getDescriptor(CCCD);
        byte[] bytes=enable?BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE:BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
        waitingCccd.set(true);
        boolean submitted;
        if(Build.VERSION.SDK_INT>=33)submitted=client.writeDescriptor(d,bytes)==BluetoothStatusCodes.SUCCESS;
        else submitted=d.setValue(bytes) && client.writeDescriptor(d);
        if(!submitted){waitingCccd.set(false);return false;}
        Object result=next(6);
        Protocol.check(result==CCC_OK || result==CCC_FAILED,"Нарушен порядок включения аудио.");
        return result==CCC_OK;
    }
    @Override public void subscribe(Consumer<byte[]> packets)throws Exception{
        Protocol.check(!closed.get() && receiver==null && audio!=null,"Нет аудиоканала FM-1.");
        fast=client.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        if(mtu<MIN_MTU){
            waitingMtu.set(true);
            if(!client.requestMtu(MIN_MTU))waitingMtu.set(false);
            else waitFor(MTU_DONE,6);
        }
        if(mtu<MIN_MTU)throw new Protocol.NoAudio("Для звука по Bluetooth нужен MTU от 119 байт. Попробуйте USB.");
        if(!client.setCharacteristicNotification(audio,true))
            throw new Protocol.NoAudio("Android не включил приём звука с FM-1.");
        receiver=packets;
        if(!cccd(true)){
            receiver=null;
            client.setCharacteristicNotification(audio,false);
            throw new Protocol.NoAudio("FM-1 не подтвердил включение аудиоканала.");
        }
    }
    @Override public void unsubscribe()throws Exception{
        // Keep accepting tail notifications up to the descriptor response.
        try{Protocol.check(cccd(false),"FM-1 не подтвердил выключение аудиоканала.");}
        finally{
            receiver=null;
            if(!closed.get())client.setCharacteristicNotification(audio,false);
        }
    }
    private void notified(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){
        Consumer<byte[]> target=receiver;
        if(target==null || closed.get() || g!=client || !AUDIO.equals(c.getUuid()) || value==null ||
                value.length!=BleIma.BYTES)return;
        // Never put notifications on the synchronous command response FIFO.
        target.accept(value.clone());
    }
    @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){
        notified(g,c,value);
    }
    @Override @SuppressWarnings("deprecation")
    public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){
        notified(g,c,c.getValue());
    }
    @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
        if(closed.get() || g!=client || !IO.equals(c.getUuid()))return;
        if(status==0)events.offer(WRITTEN); else fail("Bluetooth не подтвердил отправку ("+status+").");
    }
    private void received(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] b,int status){
        if(closed.get() || g!=client || !IO.equals(c.getUuid()))return;
        if(status!=0)fail("Ошибка чтения Bluetooth ("+status+").");
        else events.offer(b==null?new byte[0]:b.clone());
    }
    @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value,int status){
        received(g,c,value,status);
    }
    @Override @SuppressWarnings("deprecation")
    public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
        received(g,c,c.getValue(),status);
    }
    @Override @SuppressWarnings("deprecation")
    public void write(byte[] q) throws Exception {
        Protocol.check(!closed.get(),"Связь закрыта.");
        priority(q[1]&255);
        int type=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
        boolean ok;
        if(Build.VERSION.SDK_INT>=33)ok=client.writeCharacteristic(data,q,type)==BluetoothStatusCodes.SUCCESS;
        else {
            data.setWriteType(type); data.setValue(q);
            ok=client.writeCharacteristic(data);
        }
        Protocol.check(ok,"Передача BLE не началась.");
        waitFor(WRITTEN,7);
    }
    @Override public byte[] read() throws Exception {
        Protocol.check(!closed.get() && client.readCharacteristic(data),"Ошибка чтения BLE.");
        Object r=next(7);
        Protocol.check(r instanceof byte[],"Сбой очереди BLE.");
        return (byte[])r;
    }
    synchronized void close(){
        if(closed.getAndSet(true))return;
        receiver=null;
        fail("Соединение закрыто.");
        if(client!=null){
            try{client.disconnect();}catch(SecurityException ignored){}
            try{client.close();}catch(SecurityException ignored){}
        }
    }
}
