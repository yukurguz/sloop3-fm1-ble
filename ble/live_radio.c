/* SPDX-License-Identifier: GPL-3.0-only
 * Project service in the music image. The same 20-byte ATT characteristic as
 * test.2, with its two WL82 vectors sharing the firmware's normal SSP. No MIDI
 * hooks, project operations, flash lookups or screen calls from interrupts. */
#include "live_radio.h"
#include "mailbox.h"
#include "../hal/fm1/irq.h"
#include "../hal/fm1/board.h"
#include "../hal/fm1/sys.h"
#include "../hal/fm1/flash.h"

/* A write carries one whole 20-byte mailbox frame. MTU 23 + 4 for L2CAP
 * fits the default 27-octet link layer, including before MTU negotiation.
 * No need for the MIDI stack's max-length PDUs or kilobyte TX ring. */
#define BLE_API static
#ifdef S3_CAPTURE
#define BLE_ATT_MTU_MAX 119u
#define BLE_LL_MAX_OCTETS 123u
#define BLE_LL_TX_RING 256u
/* Both 116-byte payloads are separate from the control ring. A burst of
 * notifications cannot consume the space needed for the next ATT reply.
 * Only the radio interrupt and foreground under radio_hold touch them. */
static struct {
    uint8_t packet[2][116];
    uint8_t head, count, authenticated, last, inflight;
    volatile uint8_t valid;
} audio_tx;
static int audio_queued(void);
static unsigned audio_dequeue(uint8_t *pdu);
static void audio_drop(void) { audio_tx.valid=0; audio_tx.count=0; }
static void audio_ack(uint8_t seq)
{
    if (audio_tx.last==seq) audio_tx.inflight=0;
}
#else
#define BLE_ATT_MTU_MAX 23u
#define BLE_LL_MAX_OCTETS 27u
#define BLE_LL_TX_RING 128u
#endif
#ifdef S3_RF_SOLO
#define BLE_HW_IRQ_PRIO 2u              /* test.2 until irq_start_with_radio() */
#else
#define BLE_HW_IRQ_PRIO 0u              /* below TIMER5 (1), both BLE vectors equal */
#endif
#ifdef S3_RF_BOOT
/* Only completed advertising events count. RX noise cannot release audio. */
static volatile uint8_t s3_adv_events;
static uint32_t s3_adv_at;
static inline void s3_adv_seen(int adv, uint32_t now)
{
    if (!adv || s3_adv_events>=2u) return;
    /* Ignore a retriggered IRQ. The configured advertising interval is
     * 100 ms, and only the first two distinct intervals are needed. */
    if (s3_adv_events && (uint32_t)(now-s3_adv_at)<50000u*60u) return;
    s3_adv_at=now;
    ++s3_adv_events;
}
static uint8_t attached;
#ifdef S3_RF_GATE
/* Equal-priority radio IRQs never preempt each other. Once the music timer
 * starts it can preempt either one. This is a stage, not a faulting PC. */
static volatile uint32_t s3_irq_stage __attribute__((section(".noinit.ble")));
#endif
#endif
#include "ble_stack.c"
#include "ble_vm.c"

#define COLD __attribute__((section(".xtext.radio")))
static uint8_t initialized;
static volatile uint8_t armed;

BLE_API void ble_app_state(void)
{
#ifdef S3_CAPTURE
    audio_tx.authenticated=audio_tx.inflight=0;
    audio_drop();
#endif
    connection(armed && ble_connected());
}
BLE_API void ble_app_midi_in(uint32_t p,uint16_t t,uint16_t l) { (void)p; (void)t; (void)l; }
BLE_API int ble_app_midi_peek(uint32_t *p,uint32_t *t) { (void)p; (void)t; return 0; }
BLE_API void ble_app_midi_pop(void) {}

#if BLE_HW_WL82
_Static_assert(FM1_IRQ_BLE_RX==29 && FM1_IRQ_BLE_EVENT==45, "check radio IRQ ownership");
/* TX buffers only need our own largest PDU, with room for a possible MIC.
 * The incoming DMA area stays full-size even for malformed packets. */
_Static_assert(HW_TXBUF>=sizeof bll.adv-2 && HW_TXBUF>=sizeof bll.sr-2 &&
               HW_TXBUF>=sizeof bll.ctrl[0]+4 && HW_TXBUF>=BLE_LL_MAX_OCTETS+4 &&
               HW_TXBUF%4==0 && HW_RXBUF==264, "check WL82 DMA buffers");
/* Called exactly twice by the pinned board support code, while masked. Do
 * not clear pending interrupts or change any other vector or priority. */
COLD void fble2_irq_attach(uint32_t n,void (*handler)(void),uint32_t priority)
{
    volatile uint32_t *vectors=(volatile uint32_t *)0x01c7fe00;
    unsigned shift=(n&7u)*4u;
    vectors[n]=(uint32_t)(uintptr_t)handler;
    FM1_ICFG(n)=(FM1_ICFG(n)&~(15u<<shift)) | ((priority*2u)<<shift);
}

static int trim_read(void *ctx,uint32_t a,uint8_t *out,uint32_t n)
{
    (void)ctx;
    /* The four VM candidates are in the same plain window as the
     * sample bank. Keep XIP available to both cores throughout boot. */
    if (a<0x93000u || a>=0x100000u || n>128u || n>0x100000u-a || !flash_xip_on()) {
#ifdef S3_RF_BOOT
        *(int *)ctx = 1; /* VM probing may continue after a failed candidate */
#endif
        return -1;
    }
    memcpy(out,(const void *)(uintptr_t)(FLASH_WIN+a-0x4000u),n);
    return 0;
}

#ifdef S3_RF_GATE
COLD uint32_t live_irq_trace(void)
{
    return (s3_irq_stage << 16) | (fm1_ble_bc.irqs & 0xffffu);
}
#endif
COLD uint32_t live_radio_boot_trace(void)
{
    /* The BSP retains these words through a watchdog reset. Read only
     * from the primary image, before the extension's CRC is known. */
    uint32_t step=fm1_ble_bc.now;
    return (step>>24)==0xB1u ? (step&0xffffffu) | ((fm1_ble_bc.gop&255u)<<24) : 0;
}
#endif

/* Serialize just the two producers of mailbox events. TIMER5 must still
 * service panel and USB while the main loop takes or publishes a frame. */
static void radio_hold(int hold)
{
#if BLE_HW_WL82
    fm1_ble_sync();
    fm1_ble_irqs_hold(hold);
    fm1_ble_sync();
#else
    if (hold) irq_off(); else irq_on();
#endif
}

#ifdef S3_CAPTURE
_Static_assert(BLE_ATT_MTU_MAX == sizeof audio_tx.packet[0]+3 &&
               BLE_LL_MAX_OCTETS == BLE_ATT_MTU_MAX+4 && H_AUDIO < 256,
               "one notification per LL PDU");

static int audio_link(void)
{
    return armed && linked && audio_tx.authenticated && batt.ccc_midi &&
           !bll.term_rx && bll.lproc!=P_TERM &&
           ble_att_mtu()==BLE_ATT_MTU_MAX && ble_ll_tx_octets()==BLE_LL_MAX_OCTETS;
}

/* Called from the RAM-resident TX dispatch after LL control and L2CAP.
 * The baseband owns the retransmission once this copy is handed to DMA. */
static int audio_queued(void)
{
    if (audio_tx.count && !audio_link()) audio_drop();
    return audio_tx.count;
}

static unsigned audio_dequeue(uint8_t *pdu)
{
    static const uint8_t header[]={2,BLE_LL_MAX_OCTETS,BLE_ATT_MTU_MAX,0,
                                   L2CAP_CID_ATT,0,0x1b,H_AUDIO,0};
    memcpy(pdu,header,sizeof header);
    memcpy(pdu+sizeof header,audio_tx.packet[audio_tx.head],sizeof audio_tx.packet[0]);
    audio_tx.head^=1;
    --audio_tx.count;
    /* ble_ll_hw_tx increments handed after this call. Only two packets
     * may be in DMA, so the 8-bit sequence is unambiguous across wrap. */
    audio_tx.last=(uint8_t)(bll.handed+1u);
    audio_tx.inflight=1;
    return BLE_LL_MAX_OCTETS;
}

int live_audio_ready(void)
{
    if (!armed) return 0;
    radio_hold(1);
    int ok=audio_link();
    audio_tx.valid=(uint8_t)ok;
    radio_hold(0);
    return ok;
}

/* An IRQ clears the flag even if the codec has no data. A restored CCCD,
 * DLE or MTU must not resume a previous capture without a fresh START. */
int live_audio_valid(void) { return audio_tx.valid; }

int live_audio_notify(const uint8_t *packet)
{
    if (!armed || !packet) return -1;
    int result=-1;
    radio_hold(1);
    if (audio_tx.valid && audio_link()) {
        result=0;
        if (!pending && audio_tx.count<2u) {
            unsigned i=audio_tx.head ^ audio_tx.count;
            memcpy(audio_tx.packet[i],packet,sizeof audio_tx.packet[i]);
            ++audio_tx.count;
            ble_sig_want_fast();  /* one parameter update on a slow link */
            result=1;
        }
    }
    radio_hold(0);
    return result;
}

int live_audio_drained(void)
{
    if (!armed) return 1;
    radio_hold(1);
    int done=!audio_tx.count && !audio_tx.inflight;
    radio_hold(0);
    return done;
}

void live_audio_clear(void)
{
    if (!armed) return;
    radio_hold(1);
    audio_drop();
    radio_hold(0);
}
#endif

#ifdef S3_RF_BOOT
COLD int live_radio_prepared(void) { return initialized; }
COLD int live_radio_events(void) { return s3_adv_events; }
COLD int live_radio_established(void)
{
    /* A CONNECT_IND alone does not prove reception of a data packet. */
    return linked && *(volatile const uint8_t *)&bll.established;
}
/* This entry is linked for temporary boot RAM, not available once the
 * project reader reuses it. There is no call to it from live_radio_start. */
__attribute__((section(".rfinit"),noinline))
int live_radio_prepare(void)
{
    if (initialized || armed || time_mhz()!=60u) return 0;
#else
static inline __attribute__((always_inline)) int prepare_in_music(void)
{
#endif
#if BLE_HW_WL82
    fm1_ble_bc.now=0;
    fm1_ble_bc.gop=0;
#ifdef S3_RF_GATE
    s3_irq_stage=0;
    fm1_ble_bc.irqs=0;
#endif
    fm1_ble_step(FM1_BLE_STEP_SET_ON);
    sys_wdt_feed();
    struct ble_vm_info info;
    struct ble_rf_trims trims={0};
#ifdef S3_RF_BOOT
    int read_fault=0;
    int found=ble_vm_scan(trim_read,&read_fault,&info,&trims,0,0);
    if (read_fault || info.read_err) return 0;
#else
    int found=ble_vm_scan(trim_read,0,&info,&trims,0,0);
    if (info.read_err) return 0;
#endif
    if (!found) {
        static const struct ble_rf_trims board={{11,11},{1,7,4,7,11,1,7},{0},{0}};
        trims=board;
        fm1_rf_cal_on=1;
    } else fm1_rf_cal_on=0;
    fm1_ble_step(FM1_BLE_STEP_STACK_INIT);
#ifndef S3_RF_BOOT
    /* irq_start already enabled the interrupt controller. Only RX and
     * EVENT are held during the calibration. Keep TIMER5 and USB alive. */
    irq_off();
    ble_hw_wl82_attach();
    irq_on();
#endif
#endif
    uint8_t addr[6];
    ble_hw_rand(addr,6);
    addr[5]|=0xc0u;
#if BLE_HW_WL82 && defined(S3_RF_SOLO)
    /* Like test.2, install the two radio vectors before stack and RF init.
     * Stay in CLI until advertising is armed. No TIMER5 or USB yet. */
    irq_reset_sources();
    ble_hw_wl82_attach();
#endif
    ble_init(addr,1);
#if BLE_HW_WL82
    sys_wdt_feed();
    ble_hw_wl82_start(&trims);
#ifdef S3_RF_BOOT
    if (!fm1_ble_rf_stat.ran || fm1_ble_rf_stat.section!=FM1_RF_SECT_DONE ||
        fm1_ble_rf_stat.bad_op || !fm1_ble_rf_stat.burst ||
        fm1_ble_rf_stat.bbp_timeouts || fm1_ble_rf_stat.spi_timeouts ||
        (fm1_rf_cal_on ? (!fm1_rfc_scanned || !fm1_rfc_trimmed ||
                          fm1_rfc_scan_rc || fm1_rfc_trim_rc) :
                         (info.have!=BLE_VM_ALL || !info.ok187 || !fm1_ble_rf_stat.scan_found)))
        return 0;
#else
    /* RF group 5 briefly masks CPU interrupts to ramp the analogue
     * section from RAM. Resume TIMER5 even if the bootstrap did not
     * preserve its enable bit. Both BLE sources are still held. */
    irq_on();
#endif
    sys_wdt_feed();
    fm1_ble_step(FM1_BLE_STEP_STARTED);
#endif
    initialized=1;
    return 1;
}

#if defined(S3_RF_CHECK) && !defined(S3_RF_BOOT)
COLD int live_radio_needs_boot(void) { return !initialized; }
__attribute__((section(".xtext.radio.start")))
#else
COLD
#endif
void live_radio_start(void)
{
    if (armed || time_mhz()!=60u) return;
#ifdef S3_RF_BOOT
    if (!initialized) return;
#if !defined(S3_RF_SOLO) || !BLE_HW_WL82
    if (!attached) {
#if BLE_HW_WL82
        /* irq_start() has now installed TIMER5 and cleared the other
         * sources. Attach just the two BLE vectors, initially masked. */
        irq_off();
        ble_hw_wl82_attach();
        irq_on();
#endif
        attached=1;
    }
#endif
#else
    if (!initialized && !prepare_in_music()) return;
#endif
    radio_hold(1);
    /* A very quick off/on may race delivery of the previous LL_TERMINATE.
     * Retire that link before accepting traffic for the new session. */
    if (ble_connected()) ll_close(BLE_ERR_REMOTE_USER);
    armed=1;
#if BLE_HW_WL82
    fm1_ble_step(FM1_BLE_STEP_ENABLE);
#endif
    ble_enable(1);
#if BLE_HW_WL82
    fm1_ble_step(FM1_BLE_STEP_IRQS_ON);
#ifdef S3_RF_SOLO
    if (!attached) {
        uint32_t cfg=fm1_icfg()|0x100u;
        __asm__ volatile("icfg = %0" :: "r"(cfg) : "memory");
        attached=1;
        radio_hold(0);
        irq_on();
        return;
    }
#endif
#endif
    radio_hold(0);
}

COLD void live_radio_stop(void)
{
    if (!armed) return;
    radio_hold(1);
    armed=0;
    connection(0);
#ifdef S3_CAPTURE
    audio_tx.authenticated=audio_tx.inflight=0;
    audio_drop();
#endif
    /* Let the ISR send the termination and retire the link. No advertising
     * or mailbox traffic is accepted after this point. */
    ble_enable(0);
    radio_hold(0);
}

int live_radio_up(void) { return armed; }
int live_radio_linked(void) { return linked; }
uint32_t live_radio_epoch(void) { return generation; }
#ifdef S3_RF_SOLO
/* For the final short critical section after the silent DMA test. */
int live_radio_pending(void) { return pending; }
#endif

uint32_t live_radio_pin(void)
{
    uint32_t r;
    ble_hw_rand((uint8_t *)&r,sizeof r);
    return 100000u+r%900000u;
}

unsigned live_radio_take(uint8_t q[20],uint32_t epoch)
{
    if (!pending) return 0;
    radio_hold(1);
    unsigned n=(linked && generation==epoch)?pending:0;
    if (n) memcpy(q,inbox,n);
    radio_hold(0);
    return n;
}

void live_radio_reply(const uint8_t r[20],unsigned n,uint32_t epoch)
{
    if (!armed) return;
    radio_hold(1);
#ifdef S3_CAPTURE
    /* Only the response to this link's outstanding AUTH may open audio.
     * Toggling CCCD does not manufacture a new mailbox connection. */
    if (generation==epoch && linked && pending==6 && inbox[1]==1 &&
        n==4 && r[0]==inbox[0] && r[1]==1 && !r[2] && r[3]==1)
        audio_tx.authenticated=1;
#endif
    publish_reply(r,n,epoch);
    radio_hold(0);
}
