// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Context;
import android.os.Build;
import android.os.ParcelUuid;
import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** All operations run serially on the worker. Callbacks only deliver completion. */
@SuppressLint("MissingPermission")
final class Radio extends BluetoothGattCallback implements Protocol.Wire {
    static final UUID SERVICE=UUID.fromString("fa13e001-2a54-49d6-91c7-8c11aa35f458");
    static final UUID IO=UUID.fromString("fa13e002-2a54-49d6-91c7-8c11aa35f458");
    private final Runnable lost;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final ArrayBlockingQueue<Object> events=new ArrayBlockingQueue<>(8);
    private volatile BluetoothGatt client;
    private BluetoothGattCharacteristic data;
    private volatile boolean linked;
    private static final Object CONNECTED=new Object(), DISCOVERED=new Object(), WRITTEN=new Object();

    Radio(Runnable lost){this.lost=lost;}
    private void fail(String msg){events.offer(new IOException(msg));}
    private Object next(int seconds) throws Exception {
        Object e=events.poll(seconds,TimeUnit.SECONDS);
        if(e instanceof IOException)throw (IOException)e;
        Protocol.check(!closed.get(),"Соединение закрыто.");
        Protocol.check(e!=null,"Нет ответа. Проверь режим PHONE на FM-1 и попробуй снова.");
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
        client.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        linked=true;
    }

    @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){
        if(closed.get())return;
        if(status==BluetoothGatt.GATT_SUCCESS && state==BluetoothProfile.STATE_CONNECTED){
            events.offer(CONNECTED);
        } else if(state==BluetoothProfile.STATE_DISCONNECTED || status!=0) {
            fail("Связь с FM-1 потеряна. Дождись завершения записи на его экране.");
            if(linked)lost.run();
        }
    }
    @Override public void onServicesDiscovered(BluetoothGatt g,int status){
        if(status==0)events.offer(DISCOVERED); else fail("Сервис FM-1 не отвечает.");
    }
    @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
        if(!IO.equals(c.getUuid()))return;
        if(status==0)events.offer(WRITTEN); else fail("Bluetooth не подтвердил отправку ("+status+").");
    }
    private void received(BluetoothGattCharacteristic c,byte[] b,int status){
        if(!IO.equals(c.getUuid()))return;
        if(status!=0)fail("Ошибка чтения Bluetooth ("+status+").");
        else events.offer(b==null?new byte[0]:b.clone());
    }
    @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value,int status){
        received(c,value,status);
    }
    @Override @SuppressWarnings("deprecation")
    public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
        received(c,c.getValue(),status);
    }
    @Override @SuppressWarnings("deprecation")
    public void write(byte[] q) throws Exception {
        Protocol.check(!closed.get(),"Связь закрыта.");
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
        fail("Соединение закрыто.");
        if(client!=null)try{client.disconnect();client.close();}catch(SecurityException ignored){}
    }
}
