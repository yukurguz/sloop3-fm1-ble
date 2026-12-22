/* SPDX-License-Identifier: GPL-3.0-only
 * Real LL, L2CAP, adapted ATT and LIVE mailbox. Only the baseband/IRQ mask
 * are simulated; all packets are exchanged in process, with no Bluetooth.
 */
#include <assert.h>
#include <stdio.h>
#include <stdint.h>
#include <string.h>

#define FELUCCA_BLE_HW 1
#define BLE_CENTRAL 0
#define BLE_DIAG 0
#define BLE_DEVICE_NAME "S3 Projects"
#include "live_radio.c"

/* Use the upstream test double with a ticking clock for connection events. */
#define ble_hw_time_us static_clock
#include "ble_hw_stub.c"
#undef ble_hw_time_us
static uint32_t now_us;
BLE_API uint32_t ble_hw_time_us(void) { return now_us; }

static unsigned mhz=48, masked;
uint32_t time_mhz(void) { return mhz; }
void irq_off(void) { assert(!masked); masked=1; }
void irq_on(void) { assert(masked); masked=0; }

static void connect_phone(void)
{
    now_us=0xffff0000u;  /* rollover near the first exchanges */
    uint8_t p[36]={0x85,34,1,2,3,4,5,6};
    memcpy(p+8,bll.addr,6);
    p[14]=0x12; p[15]=0x79; p[16]=0xe5; p[17]=0x57;
    p[21]=2; p[24]=12; p[28]=100;
    memset(p+30,255,5); p[35]=7;
    assert(ble_ll_hw_connect_ind(p,sizeof p));
    assert(live_radio_linked());
#ifdef S3_RF_BOOT
    assert(!live_radio_established());
#endif
    /* Feature discovery, followed by the central asking for 251-byte PDUs.
     * Both our advertisement and the negotiated payload fit the DMA slots. */
    const uint8_t features[11]={3,9,LL_FEATURE_REQ,255};
    uint8_t tx[BLE_LL_MAX_OCTETS+2];
    ble_ll_hw_rx(features,sizeof features);
#ifdef S3_RF_BOOT
    assert(live_radio_established());
#endif
    assert(ble_ll_hw_tx(tx)==11 && tx[2]==LL_FEATURE_RSP);
    assert(!!(tx[3]&BLE_FEAT_DLE)==(BLE_LL_MAX_OCTETS>27));
    ble_ll_hw_tx_acked();
    const uint8_t lengths[]={3,9,LL_LENGTH_REQ,251,0,0x48,8,251,0,0x48,8};
    ble_ll_hw_rx(lengths,sizeof lengths);
    assert(ble_ll_hw_tx(tx)==11 && tx[2]==LL_LENGTH_RSP);
    assert(tx[3]==BLE_LL_MAX_OCTETS && tx[7]==BLE_LL_MAX_OCTETS);
    ble_ll_hw_tx_acked();
}

static void transact(const uint8_t *request, unsigned n,
                     const uint8_t *response, unsigned m, int more)
{
    uint8_t p[BLE_LL_MAX_OCTETS+2]={2,4+n,n,0,4,0}; /* LL + L2CAP (CID 4 ATT) */
    assert(!masked && n<=BLE_ATT_MTU_MAX && m<=BLE_ATT_MTU_MAX);
    memcpy(p+6,request,n);
    ble_ll_hw_rx(p,6+n);
    unsigned size=ble_ll_hw_tx(p);
    assert(size==6+m && p[0]==(2|more<<4) && p[1]==4+m && p[2]==m && !p[3] && p[4]==4 && !p[5]);
    assert(!memcmp(p+6,response,m));
    ble_ll_hw_tx_acked();
}

static void exchange(const uint8_t *request, unsigned n,
                     const uint8_t *response, unsigned m)
{
    assert(!ble_ll_hw_tx_pending());
    transact(request,n,response,m,0);
}

static void discover(void)
{
    static const uint8_t mtu[]={2,0x05,0x02}, max_mtu[]={3,BLE_ATT_MTU_MAX,0};
    static const uint8_t service[]={0x10,H_MIDI,0,255,255,0x00,0x28};
    static const uint8_t characteristic[]={8,H_MIDI_D,0,255,255,3,0x28};
    uint8_t group[]={0x11,20,H_MIDI,0,H_LAST,0,0x58,0xf4,0x35,0xaa,0x11,0x8c,0xc7,0x91,
                    0xd6,0x49,0x54,0x2a,1,0xe0,0x13,0xfa};
    uint8_t decl[BLE_ATT_MTU_MAX>=44?44:23]={9,21,H_MIDI_D,0,0x0a,H_MIDI_IO,0};
    memcpy(decl+7,group+6,16);
    decl[19]=2;
#ifdef S3_CAPTURE
    uint8_t audio[]={8,H_AUDIO_D,0,255,255,3,0x28};
    uint8_t single[23]={9,21,H_AUDIO_D,0,0x10,H_AUDIO,0};
    memcpy(single+7,group+6,16);
    single[19]=3;
    memcpy(decl+23,single+2,21);
    /* Discovery must work even before the phone raises its ATT MTU. */
    assert(ble_att_mtu()==23);
    exchange(characteristic,sizeof characteristic,decl,23);
    exchange(audio,sizeof audio,single,sizeof single);
#endif
    exchange(mtu,sizeof mtu,max_mtu,sizeof max_mtu);
    exchange(service,sizeof service,group,sizeof group);
    exchange(characteristic,sizeof characteristic,decl,sizeof decl);
#ifdef S3_CAPTURE
    uint8_t find[]={4,H_AUDIO,0,255,255}, info[20]={5,2,H_AUDIO,0};
    memcpy(info+4,single+7,16);
    exchange(find,sizeof find,info,sizeof info);
    find[1]=H_AUDIO_CCC;
    const uint8_t ccc[]={5,1,H_AUDIO_CCC,0,2,0x29};
    exchange(find,sizeof find,ccc,sizeof ccc);
#endif
}

#ifdef S3_CAPTURE
/* Real ATT+LL, with the application outcome of the PIN check supplied by
 * this test. Exercise the same successful AUTH reply the foreground sends. */
static void auth_reply(uint32_t epoch,int success)
{
    const uint8_t w[]={0x12,H_MIDI_IO,0,8,1,0xa0,0x86,1,0};
    uint8_t app[20]={8,1,!success,1}, ok[]={0x13}, q[20];
    exchange(w,sizeof w,ok,sizeof ok);
    assert(live_radio_take(q,epoch)==6 && !memcmp(q,w+3,6));
    live_radio_reply(app,success?4:3,epoch);
    assert(!masked);
}

static void audio_packet(uint8_t p[116],unsigned n)
{
    for (int i=0;i<116;i++) p[i]=(uint8_t)(n*13u+i);
    memcpy(p,&n,sizeof n);
}

static void audio_expect(unsigned n,int more)
{
    uint8_t wire[127], expected[116], *p=wire+1;
    uint8_t header[]={2|(more<<4),123,119,0,4,0,0x1b,H_AUDIO,0};
    wire[0]=wire[126]=0x55;
    assert(ble_ll_hw_tx(p)==125 && wire[0]==0x55 && wire[126]==0x55);
    audio_packet(expected,n);
    assert(!memcmp(p,header,9) && !memcmp(p+9,expected,116));
    assert(!live_audio_drained());
    ble_ll_hw_tx_acked();
    assert(live_audio_drained()==!more);
}

static void test_capture(void)
{
    uint32_t epoch=live_radio_epoch();
    uint8_t p[116]={0}, q[20], tx[125];
    const uint8_t enable[]={0x12,H_AUDIO_CCC,0,1,0},disable[]={0x12,H_AUDIO_CCC,0,0,0};
    const uint8_t read_ccc[]={0x0a,H_AUDIO_CCC,0},off[]={0x0b,0,0},on[]={0x0b,1,0};
    const uint8_t bad[]={0x12,H_AUDIO_CCC,0,2,0},err[]={1,0x12,H_AUDIO_CCC,0,0x13};
    const uint8_t read[]={0x0a,H_AUDIO,0},denied[]={1,0x0a,H_AUDIO,0,ATT_ERR_READ};
    const uint8_t write[]={0x12,H_AUDIO,0,1},reject[]={1,0x12,H_AUDIO,0,ATT_ERR_WRITE};
    const uint8_t ok[]={0x13}, low[]={2,118,0}, hi[]={2,119,0}, mtu[]={3,119,0};
    assert(!live_audio_ready() && live_audio_notify(p)==-1);
    exchange(read,sizeof read,denied,sizeof denied);
    exchange(write,sizeof write,reject,sizeof reject);
    /* A larger MTU must not enlarge the command mailbox. */
    uint8_t long_req[119]={0x12,H_MIDI_IO,0};
    const uint8_t long_err[]={1,0x12,H_MIDI_IO,0,ATT_ERR_PDU};
    exchange(long_req,sizeof long_req,long_err,sizeof long_err);
    assert(!live_radio_take(q,epoch));
    exchange(read_ccc,sizeof read_ccc,off,sizeof off);
    exchange(bad,sizeof bad,err,sizeof err);
    exchange(enable,sizeof enable,ok,sizeof ok);
    exchange(read_ccc,sizeof read_ccc,on,sizeof on);
    assert(live_radio_epoch()==epoch && !live_audio_ready());
    auth_reply(epoch,0);
    assert(!live_audio_ready() && live_audio_notify(p)==-1);
    auth_reply(epoch,1);
    assert(live_audio_ready() && live_audio_valid() && live_audio_notify(NULL)==-1);
    /* No queued data. Each loss and recovery occurs entirely between
     * foreground polls. Only an explicit new START may re-enable audio. */
    exchange(disable,sizeof disable,ok,sizeof ok);
    exchange(enable,sizeof enable,ok,sizeof ok);
    assert(!live_audio_valid() && live_audio_notify(p)==-1);
    assert(live_audio_ready() && live_audio_valid());
    exchange(low,sizeof low,mtu,sizeof mtu);
    exchange(hi,sizeof hi,mtu,sizeof mtu);
    assert(!live_audio_valid() && live_audio_notify(p)==-1);
    assert(live_audio_ready() && live_audio_valid());

    /* On a slow link a connection parameter request precedes the first
     * notification. Server acceptance cannot force the central's interval. */
    assert(ble_ll_interval()==12 && live_audio_notify(p)==1);
    assert(ble_ll_hw_tx(tx)==18 && tx[0]==0x12 && tx[4]==5 && tx[6]==0x12);
    ble_ll_hw_tx_acked();
    transact(disable,sizeof disable,ok,sizeof ok,0);
    assert(!live_audio_ready() && live_audio_notify(p)==-1 && !ble_ll_hw_tx_pending());
    exchange(enable,sizeof enable,ok,sizeof ok);
    assert(live_radio_epoch()==epoch && live_audio_ready());
    assert(live_audio_drained());
    assert(live_audio_notify(p)==1 && !live_audio_drained());
    live_audio_clear();
    assert(live_audio_drained() && !ble_ll_hw_tx_pending() && !live_audio_valid());
    assert(live_audio_ready());
    /* Hold both DMA acknowledgements, including across a manual clear.
     * STOP must wait for the second frame even after both left the FIFO. */
    assert(live_audio_notify(p)==1 && live_audio_notify(p)==1);
    assert(ble_ll_hw_tx(tx)==125 && ble_ll_hw_tx(tx)==125);
    assert(!live_audio_drained() && !ble_ll_hw_tx_pending());
    assert(live_audio_notify(p)==1);
    live_audio_clear();
    assert(!live_audio_drained() && !ble_ll_hw_tx_pending());
    ble_ll_hw_tx_acked();
    assert(!live_audio_drained());
    ble_ll_hw_tx_acked();
    assert(live_audio_drained());
    assert(live_audio_ready());

    /* A subscription flap during STOP, after the last software entry
     * has gone to DMA. A late ACK cannot validate the interrupted take. */
    uint8_t ccmd[]={2,9,5,0,4,0,0x52,H_AUDIO_CCC,0,0,0};
    assert(live_audio_notify(p)==1 && ble_ll_hw_tx(tx)==125);
    ble_ll_hw_rx(ccmd,sizeof ccmd);
    ccmd[9]=1;
    ble_ll_hw_rx(ccmd,sizeof ccmd);
    assert(!live_audio_valid() && !live_audio_drained() && !ble_ll_hw_tx_pending());
    ble_ll_hw_tx_acked();
    assert(live_audio_drained() && !live_audio_valid() && live_audio_notify(p)==-1);
    assert(live_audio_ready());

    /* DLE includes the peer's time limit. 1095 us cannot carry 123 B in
     * one LL PDU. Never leave an old fragment behind on downgrade. */
    uint8_t dle[]={3,9,LL_LENGTH_REQ,251,0,0x47,4,27,0,0x48,1};
    assert(live_audio_notify(p)==1);
    for (int i=0;i<2;i++) {
        ble_ll_hw_rx(dle,sizeof dle);
        assert(ble_ll_hw_tx(tx)==11 && tx[0]==3 && tx[2]==LL_LENGTH_RSP);
        ble_ll_hw_tx_acked();
        assert(!ble_ll_hw_tx_pending());
        dle[5]++;
    }
    assert(!live_audio_valid() && live_audio_notify(p)==-1);
    assert(live_audio_ready() && live_audio_valid());

    /* Two application data slots, independent of the mailbox. Reading
     * the full 20-byte reply must preempt both audio packets losslessly. */
    const uint8_t wr[]={0x12,H_MIDI_IO,0,23,7}, rd[]={0x0a,H_MIDI_IO,0};
    uint8_t reply[21]={0x0b,23,7};
    for (unsigned i=0;i<10000;i++) {
        audio_packet(p,2*i);
        assert(live_audio_notify(p)==1);
        audio_packet(p,2*i+1);
        assert(live_audio_notify(p)==1);
        memset(p,0,sizeof p);
        assert(live_audio_notify(p)==0);
        if (i%17==0) {
            transact(wr,sizeof wr,ok,sizeof ok,1);
            assert(live_radio_take(q,epoch)==2 && q[0]==23 && q[1]==7);
            reply[20]=(uint8_t)i;
            live_radio_reply(reply+1,20,epoch);
            transact(rd,sizeof rd,reply,sizeof reply,1);
        }
        audio_expect(2*i,1);
        audio_expect(2*i+1,0);
        assert(!ble_ll_hw_tx_pending() && !masked);
    }
    exchange(wr,sizeof wr,ok,sizeof ok);
    assert(live_audio_notify(p)==0); /* unprocessed command */
    live_radio_reply(reply+1,20,epoch);
    assert(live_audio_notify(p)==1 && ble_ll_hw_tx(tx)==125);
    assert(live_audio_notify(p)==1 && !live_audio_drained());
    const uint8_t term[]={3,2,LL_TERMINATE_IND,BLE_ERR_REMOTE_USER};
    ble_ll_hw_rx(term,sizeof term);
    assert(!live_audio_valid() && !live_audio_ready() && live_audio_notify(p)==-1 && !ble_ll_hw_tx_pending());
    ble_ll_hw_event_end(0,1);
    assert(live_audio_drained());
    connect_phone();
    discover();
    exchange(read_ccc,sizeof read_ccc,off,sizeof off);
    exchange(enable,sizeof enable,ok,sizeof ok);
    uint8_t stale[20]={8,1,0,1};
    live_radio_reply(stale,4,epoch);
    assert(!live_audio_ready() && live_audio_notify(p)==-1 && epoch!=live_radio_epoch());
    exchange(disable,sizeof disable,ok,sizeof ok);
    puts("CAPTURE radio OK: AUTH and CCCD isolation, MTU 119, DLE 123/time guard,"
         " 20000 precise 116-byte notifications, MD, control priority, backpressure,"
         " ordered LL ACK, DMA drain, clear, CCCD/MTU/DLE flaps, disconnect and stale epoch.");
}
#endif

int main(void)
{
    uint8_t write[23]={0x12,H_MIDI_IO,0}, ok[]={0x13}, q[20], reply[21]={0x0b};
    const uint8_t read[]={0x0a,H_MIDI_IO,0}, busy[]={1,0x12,H_MIDI_IO,0,ATT_ERR_PDU};
    live_radio_start();
    assert(!live_radio_up());  /* never reconfigure a clock */
#ifdef S3_RF_BOOT
    assert(!live_radio_prepare() && !live_radio_prepared());
    mhz=60;
    live_radio_start();
    assert(!live_radio_up() && !attached);
    assert(live_radio_prepare() && live_radio_prepared());
    assert(!live_radio_up() && !attached && !live_radio_events());
    assert(!live_radio_prepare());
#endif
    mhz=60;
    live_radio_start();
    assert(live_radio_up() && !live_radio_linked() && bll.state==LL_ADV);
#ifdef S3_RF_BOOT
    s3_adv_seen(0,100);
    assert(!live_radio_events() && attached);
    s3_adv_seen(1,UINT32_MAX-100u);
    s3_adv_seen(1,2000u);
    s3_adv_seen(0,6000000u);
    assert(live_radio_events()==1);
    s3_adv_seen(1,6000000u);
    assert(live_radio_events()==2);
    puts("RF boot: no warm calibration, spurious events and duplicate IRQ ignored, rollover OK");
#endif
    connect_phone();
    discover();
#ifdef S3_CAPTURE
    test_capture();
#endif
    uint32_t epoch=live_radio_epoch();
    uint32_t pin=live_radio_pin();
    assert(pin>=100000 && pin<=999999);
    live_radio_start();
    assert(live_radio_linked() && epoch==live_radio_epoch());

    /* A one-byte application frame is too short. A second outstanding
     * request cannot replace an earlier one, and reads stay empty while the
     * main loop is busy or the flash window is off. */
    exchange(write,4,busy,sizeof busy);
    exchange(write,23,ok,sizeof ok);
    exchange(write,23,busy,sizeof busy);
    exchange(read,sizeof read,reply,1);
    /* Simulate a 405 ms sector erase. The application cannot publish a
     * response, but ATT can acknowledge packets and keep the link alive. */
    for (unsigned i=0;i<27;i++) {
        now_us+=15000;
        ble_ll_hw_event_end(i,1);
        exchange(read,sizeof read,reply,1);
    }
    assert(live_radio_linked() && live_radio_epoch()==epoch);
    assert(live_radio_take(q,epoch)==20);

    /* Peer drops after the request was taken but before publication. */
    const uint8_t term[]={3,2,LL_TERMINATE_IND,BLE_ERR_REMOTE_USER};
    ble_ll_hw_rx(term,sizeof term);
    ble_ll_hw_event_end(27,1);
    assert(!live_radio_linked() && live_radio_up() && bll.state==LL_ADV);
    connect_phone();
    exchange(write,23,ok,sizeof ok);
    live_radio_reply(q,20,epoch);
    exchange(read,sizeof read,reply,1);
    assert(!live_radio_take(q,epoch));
    epoch=live_radio_epoch();
    assert(live_radio_take(q,epoch)==20);
    live_radio_reply(q,20,epoch);

    /* Lengths 2..20, wrap the hardware clock, LL counter and TX indexes. */
    for (unsigned i=0;i<70000;i++) {
        now_us+=15000;
        ble_ll_hw_event_end((uint16_t)i,1);
        unsigned n=2+i%19;
        for (unsigned j=0;j<n;j++) write[3+j]=(uint8_t)(j+17*i);
        exchange(write,3+n,ok,sizeof ok);
        assert(live_radio_take(q,epoch)==n && !memcmp(q,write+3,n));
        for (unsigned j=0;j<n;j++) reply[j+1]=q[j]^0x55;
        live_radio_reply(reply+1,n,epoch);
        exchange(read,sizeof read,reply,n+1);
        assert(!live_radio_take(q,epoch) && epoch==live_radio_epoch());
    }
    /* A missing peer must expire, not block the next connection. */
    now_us+=1100000;
    ble_ll_hw_event_end((uint16_t)70000,0);
    assert(!live_radio_linked() && live_radio_up() && bll.state==LL_ADV);
    connect_phone();
    live_radio_stop();
    assert(!live_radio_up() && !live_radio_linked());
    live_radio_start();  /* before a termination ACK */
    connect_phone();
    discover();
    assert(live_radio_epoch()!=epoch);
    live_radio_stop();
    uint8_t p[29];
    assert(ble_ll_hw_tx(p)==4 && p[2]==LL_TERMINATE_IND);
    ble_ll_hw_tx_acked();
    assert(bll.state==LL_OFF && !live_radio_up() && !live_radio_linked());
    live_radio_start();
    assert(bll.state==LL_ADV);
    live_radio_stop();
    assert(!masked && bll.state==LL_OFF);
    puts("LIVE radio simulation OK: clock and LL rollover, ATT discovery, 20-byte mailbox,"
         " busy, stale epoch, 405 ms main-loop stall, 70000 exchanges, timeout,"
         " reconnect, stop/restart. No physical radio.");
}
