// SPDX-License-Identifier: GPL-3.0-only
package io.github.yukurguz.sloopprojects;

/** Main-thread facade. The bound foreground service owns the only GATT. */
final class BleRecorder implements CaptureSource {
    private final LiveService service;
    private BleCapture take;
    BleRecorder(LiveService service){this.service=service;}
    @Override public void start(Sink sink){
        BleCapture request=new BleCapture(sink);
        if(service!=null && (take==null || take.ended) && service.startBleCapture(request)){
            take=request;return;
        }
        new Thread(()->sink.ended("Подключите совместимый FM-1 в LIVE и завершите другие операции."),
                "FM-1-BLE-unavailable").start();
    }
    @Override public void stop(){if(take!=null)take.stop();}
}
