#include <stdio.h>
#include "btstack_config.h"
#include "btstack.h"
#include "pico/cyw43_arch.h"
#include "pico/btstack_cyw43.h"
#include "pico/stdlib.h"
#include "hardware/uart.h"
#include "hardware/gpio.h"
#include "boat_ctrl.h"

#define APP_AD_FLAGS 0x06

#define dprintf(...) do { if (stdio_usb_connected()) printf(__VA_ARGS__); } while(0)

#define XBEE_UART        uart1
#define XBEE_BAUD_RATE   9600
#define XBEE_TX_PIN    4
#define XBEE_RX_PIN    5  

// One slot per connected phone.
#define MAX_CLIENTS MAX_NR_HCI_CONNECTIONS

typedef struct {
    hci_con_handle_t con_handle;    // HCI_CON_HANDLE_INVALID when the slot is free
    bool notify_enabled;            // phone subscribed to status notifications
    bool send_pending;              // a can-send-now request is already queued
    btstack_context_callback_registration_t send_request;
} client_t;

static client_t clients[MAX_CLIENTS];

// FF mask flag sail rudder jib jib_side EE (phone → pico command)
#define CMD_LEN 8
// Field bits in the mask byte (keep in sync with BleManager.FIELD_* in the app)
#define FIELD_RADIO_FLAG 0x01
#define FIELD_SAIL       0x02
#define FIELD_RUDDER     0x04
#define FIELD_JIB        0x08
#define FIELD_JIB_SIDE   0x10

// Command state (phone → pico → xbee)
static volatile uint8_t  radio_flag      = 0;
static volatile uint8_t  sail_cmd        = 0;
static volatile uint8_t  rudder_cmd      = 45; // Starts centered (sending a value of 45 means 0°).
static volatile uint8_t  jib_cmd         = 0;
static volatile uint8_t  jib_side_cmd    = 0;
static volatile bool     first_command_received = false;

// Field ownership. Field i is mask bit (1 << i) and command byte 2 + i.
// A phone owns a field from the first packet that has its bit set until a packet
// without that bit (release) or a disconnect. Released fields keep their last value.
#define NUM_FIELDS 5
#define OWNER_NONE (-1)
static volatile uint8_t *const field_value[NUM_FIELDS] = {
    &radio_flag, &sail_cmd, &rudder_cmd, &jib_cmd, &jib_side_cmd,
};
static const char *const field_name[NUM_FIELDS] = { "flag", "sail", "rudder", "jib", "side" };
static int8_t field_owner[NUM_FIELDS];  // client slot index, or OWNER_NONE

// Telemetry state (xbee → pico → phone)
static volatile uint16_t rx_wind_angle   = 0;
static volatile uint8_t  rx_sail_angle   = 0;
static volatile uint8_t  rx_rudder_angle = 0;
static volatile uint8_t  rx_jib_angle    = 0;
static volatile uint8_t  rx_jib_side     = 0;
static volatile uint8_t  rx_dropped      = 0;

// Status packet, pico -> phone (16 bytes, built separately for each phone):
//   [ FF | yours anyones | flag sail rudder jib side | wind_hi wind_lo rx_sail rx_rudder rx_jib rx_side dropped | EE ]
// yours / anyones are field masks (same bits as the command mask). Per field:
//   mine = in both, free = in neither, other phone's = only in anyones.
// flag..side are the current command values; rx_* is telemetry from the boat.
#define STATUS_LEN 16
static uint8_t status_payload[STATUS_LEN];

// slot: the recipient's client slot index (-1 if unknown: "yours" is then empty).
static void build_status_payload(int slot) {
    uint8_t yours = 0, anyones = 0;
    for (int f = 0; f < NUM_FIELDS; f++) {
        if (field_owner[f] == OWNER_NONE) continue;
        anyones |= 1u << f;
        if (field_owner[f] == slot) yours |= 1u << f;
    }
    status_payload[0]  = 0xFF;
    status_payload[1]  = yours;
    status_payload[2]  = anyones;
    status_payload[3]  = radio_flag;
    status_payload[4]  = sail_cmd;
    status_payload[5]  = rudder_cmd;
    status_payload[6]  = jib_cmd;
    status_payload[7]  = jib_side_cmd;
    status_payload[8]  = (rx_wind_angle >> 8) & 0xFF;
    status_payload[9]  = rx_wind_angle & 0xFF;
    status_payload[10] = rx_sail_angle;
    status_payload[11] = rx_rudder_angle;
    status_payload[12] = rx_jib_angle;
    status_payload[13] = rx_jib_side;
    status_payload[14] = rx_dropped;
    status_payload[15] = 0xEE;
}

static uint8_t adv_data[] = {
    0x02, BLUETOOTH_DATA_TYPE_FLAGS, APP_AD_FLAGS,
    0x0A, BLUETOOTH_DATA_TYPE_COMPLETE_LOCAL_NAME, 'b','o','a','t','_','c','t','r','l',
};
static const uint8_t adv_data_len = sizeof(adv_data);

static void clients_init(void) {
    for (int i = 0; i < MAX_CLIENTS; i++) {
        clients[i].con_handle = HCI_CON_HANDLE_INVALID;
        clients[i].notify_enabled = false;
        clients[i].send_pending = false;
    }
    for (int f = 0; f < NUM_FIELDS; f++) field_owner[f] = OWNER_NONE;
}

static int client_slot(const client_t *c) {
    return (int)(c - clients);
}

// Free every field this phone owns (on disconnect). Values stay as they are.
static void release_all_fields(const client_t *c) {
    int owner = client_slot(c);
    for (int f = 0; f < NUM_FIELDS; f++) {
        if (field_owner[f] != owner) continue;
        field_owner[f] = OWNER_NONE;
        dprintf("[Claim] 0x%04x released %s (disconnected)\n", c->con_handle, field_name[f]);
    }
}

static int clients_connected(void);

// Failsafe: a lone phone owns every field, so nothing can be left without a
// controller (e.g. the other phone disconnected while owning the rudder).
// Call whenever the number of connected phones changes.
static void give_lone_phone_everything(void) {
    if (clients_connected() != 1) return;
    for (int i = 0; i < MAX_CLIENTS; i++) {
        if (clients[i].con_handle == HCI_CON_HANDLE_INVALID) continue;
        for (int f = 0; f < NUM_FIELDS; f++) field_owner[f] = i;
        dprintf("[Claim] 0x%04x owns everything (only phone connected)\n", clients[i].con_handle);
        return;
    }
}

static client_t *client_find(hci_con_handle_t handle) {
    for (int i = 0; i < MAX_CLIENTS; i++) {
        if (clients[i].con_handle == handle) return &clients[i];
    }
    return NULL;
}

static int clients_connected(void) {
    int n = 0;
    for (int i = 0; i < MAX_CLIENTS; i++) {
        if (clients[i].con_handle != HCI_CON_HANDLE_INVALID) n++;
    }
    return n;
}

// Called by BTstack when this client's connection can take a notification.
static void client_can_send_now(void *context) {
    client_t *c = (client_t *)context;
    c->send_pending = false;
    if (c->con_handle == HCI_CON_HANDLE_INVALID || !c->notify_enabled) return;
    build_status_payload(client_slot(c));
    att_server_notify(c->con_handle,
        ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef1_01_VALUE_HANDLE,
        status_payload, sizeof(status_payload));
}

// Queue a status notification to every subscribed phone.
static void notify_all_clients(void) {
    for (int i = 0; i < MAX_CLIENTS; i++) {
        client_t *c = &clients[i];
        if (c->con_handle == HCI_CON_HANDLE_INVALID || !c->notify_enabled || c->send_pending) continue;
        c->send_pending = true;
        c->send_request.callback = &client_can_send_now;
        c->send_request.context = c;
        att_server_request_to_send_notification(&c->send_request, c->con_handle);
    }
}

// Background status refresh: phones already get a status after every command,
// ownership change and telemetry packet; this also sends one every 10 s when
// nothing else is happening.
#define STATUS_REFRESH_PERIOD_MS 10000
static btstack_timer_source_t status_refresh_timer;

static void status_refresh_handler(btstack_timer_source_t *ts) {
    notify_all_clients();
    btstack_run_loop_set_timer(ts, STATUS_REFRESH_PERIOD_MS);
    btstack_run_loop_add_timer(ts);
}

// The controller stops advertising when a phone connects; restart it while a slot is free.
static void update_advertising(void) {
    gap_advertisements_enable(clients_connected() < MAX_CLIENTS ? 1 : 0);
}

static btstack_packet_callback_registration_t hci_event_callback_registration;

static void xbee_init(void) {
    uart_init(XBEE_UART, XBEE_BAUD_RATE);
    gpio_set_function(XBEE_TX_PIN, GPIO_FUNC_UART);
    gpio_set_function(XBEE_RX_PIN, GPIO_FUNC_UART);
    uart_set_hw_flow(XBEE_UART, false, false);
    uart_set_format(XBEE_UART, 8, 1, UART_PARITY_NONE);
}

static void xbee_send_command(uint8_t flag, uint8_t sail, uint8_t rudder, uint8_t jib, uint8_t jib_side) {
    uint8_t frame[7];
    frame[0] = 0xFF;
    frame[1] = flag;
    frame[2] = sail;
    frame[3] = rudder;
    frame[4] = jib;
    frame[5] = jib_side;
    frame[6] = 0xEE;
    uart_write_blocking(XBEE_UART, frame, sizeof(frame));
}

// Commands go to the boat as soon as a value changes, at most once per
// XBEE_MIN_INTERVAL_MS. A change inside that window is sent when it ends, so the
// latest values always go out. (At 9600 baud a 7-byte frame takes ~7 ms.)
// Once sending has started, the current values are also re-sent if nothing has
// gone out for XBEE_KEEPALIVE_MS: the boat's status LED shows "link stale" after
// 2 s without a packet, and a resend also repairs a frame lost over the radio.
#define XBEE_MIN_INTERVAL_MS 50
#define XBEE_KEEPALIVE_MS    1000
static btstack_timer_source_t xbee_send_timer;
static btstack_timer_source_t xbee_keepalive_timer;
static bool     xbee_send_timer_active = false;
static bool     xbee_send_pending      = false;
static uint32_t xbee_last_send_ms      = 0;

static void xbee_keepalive_handler(btstack_timer_source_t *ts);

static void xbee_send_now(const char *why) {
    xbee_send_pending = false;
    xbee_last_send_ms = btstack_run_loop_get_time_ms();
    xbee_send_command(radio_flag, sail_cmd, rudder_cmd, jib_cmd, jib_side_cmd);
    dprintf("[XBee] Sent (%s) flag=%u sail=%u rudder=%u jib=%u side=%u\n",
            why, radio_flag, sail_cmd, rudder_cmd, jib_cmd, jib_side_cmd);

    // Restart the keep-alive countdown from this send.
    btstack_run_loop_remove_timer(&xbee_keepalive_timer);
    btstack_run_loop_set_timer_handler(&xbee_keepalive_timer, &xbee_keepalive_handler);
    btstack_run_loop_set_timer(&xbee_keepalive_timer, XBEE_KEEPALIVE_MS);
    btstack_run_loop_add_timer(&xbee_keepalive_timer);
}

static void xbee_keepalive_handler(btstack_timer_source_t *ts) {
    UNUSED(ts);
    xbee_send_now("keep-alive");
}

static void xbee_send_timer_handler(btstack_timer_source_t *ts) {
    UNUSED(ts);
    xbee_send_timer_active = false;
    if (xbee_send_pending) xbee_send_now("change");
}

// The command values changed: send them now, or when the rate limit allows.
static void xbee_request_send(void) {
    xbee_send_pending = true;
    if (xbee_send_timer_active) return;  // already scheduled; it sends the latest values
    uint32_t elapsed = btstack_run_loop_get_time_ms() - xbee_last_send_ms;
    if (elapsed >= XBEE_MIN_INTERVAL_MS) {
        xbee_send_now("change");
        return;
    }
    btstack_run_loop_set_timer_handler(&xbee_send_timer, &xbee_send_timer_handler);
    btstack_run_loop_set_timer(&xbee_send_timer, XBEE_MIN_INTERVAL_MS - elapsed);
    btstack_run_loop_add_timer(&xbee_send_timer);
    xbee_send_timer_active = true;
}

// Telemetry packet, boat -> pico (sent by the Teensy every 500 ms):
//   FF | wind_hi wind_lo sail rudder jib side dropped | EE
// Read byte by byte, the same way the Teensy reads its own packets (read_packet in
// boat/teensy/src/monitors/serial_monitor_base.hpp), minus its stall timeout: a
// stalled half-packet is dropped anyway when the next FF arrives.
// Assumes no data byte is ever FF or EE.
#define XBEE_RX_START_FLAG   0xFF
#define XBEE_RX_END_FLAG     0xEE
#define XBEE_RX_LEN          7    // data bytes between the flags
#define XBEE_POLL_PERIOD_MS  10   // ~10 bytes per poll at most, well under the 32-byte UART FIFO
static btstack_timer_source_t xbee_poll_timer;
static uint8_t xbee_temp_buffer[XBEE_RX_LEN];
static uint8_t xbee_buffer_index   = 0;
static bool    xbee_packet_started = false;

static void xbee_drop_packet(void) {
    xbee_buffer_index = 0;
    xbee_packet_started = false;
}

// Reads every waiting byte, assembling packets into packet (XBEE_RX_LEN bytes).
// Returns true if at least one full packet was assembled during this call; the
// last such packet is in packet. A packet may span several calls.
static bool xbee_read_packet(uint8_t *packet) {
    bool completed = false;
    while (uart_is_readable(XBEE_UART)) {
        uint8_t incoming_byte = uart_getc(XBEE_UART);
        if (incoming_byte == XBEE_RX_START_FLAG) {
            xbee_buffer_index = 0;
            xbee_packet_started = true;
        }
        else if (xbee_packet_started && incoming_byte != XBEE_RX_END_FLAG) {
            if (xbee_buffer_index < XBEE_RX_LEN) xbee_temp_buffer[xbee_buffer_index++] = incoming_byte;
            else xbee_drop_packet();  // Packet is incorrect (buffer is full, but we have not reached the end flag).
        }
        else if (xbee_packet_started && incoming_byte == XBEE_RX_END_FLAG) {
            if (xbee_buffer_index == XBEE_RX_LEN) {
                memcpy(packet, xbee_temp_buffer, XBEE_RX_LEN);
                xbee_buffer_index = 0;
                xbee_packet_started = false;
                completed = true;
            }
            else xbee_drop_packet();  // Packet is incorrect (buffer is not full, but we have reached the end flag).
        }
    }
    return completed;
}

// Every XBEE_POLL_PERIOD_MS: read the boat's telemetry and pass it on to the phones.
static void xbee_poll_handler(btstack_timer_source_t *ts) {
    uint8_t packet[XBEE_RX_LEN];
    if (xbee_read_packet(packet)) {
        rx_wind_angle   = ((uint16_t)packet[0] << 8) | packet[1];
        rx_sail_angle   = packet[2];
        rx_rudder_angle = packet[3];
        rx_jib_angle    = packet[4];
        rx_jib_side     = packet[5];
        rx_dropped      = packet[6];
        dprintf("[XBee] RX wind=%u sail=%u rudder=%u jib=%u side=%u drop=%u\n",
                rx_wind_angle, rx_sail_angle, rx_rudder_angle, rx_jib_angle, rx_jib_side, rx_dropped);
        notify_all_clients();
    }
    btstack_run_loop_set_timer(ts, XBEE_POLL_PERIOD_MS);
    btstack_run_loop_add_timer(ts);
}

static void packet_handler(uint8_t packet_type, uint16_t channel, uint8_t *packet, uint16_t size) {
    UNUSED(size);
    UNUSED(channel);
    bd_addr_t local_addr;
    if (packet_type != HCI_EVENT_PACKET) return;

    uint8_t event_type = hci_event_packet_get_type(packet);
    switch(event_type){
        case BTSTACK_EVENT_STATE:
            if (btstack_event_state_get_state(packet) != HCI_STATE_WORKING) return;
            gap_local_bd_addr(local_addr);
            dprintf("BTstack up and running on %s.\n", bd_addr_to_str(local_addr));

            uint16_t adv_int_min = 800;
            uint16_t adv_int_max = 800;
            uint8_t adv_type = 0;
            bd_addr_t null_addr;
            memset(null_addr, 0, 6);
            gap_advertisements_set_params(adv_int_min, adv_int_max, adv_type, 0, null_addr, 0x07, 0x00);
            assert(adv_data_len <= 31);
            gap_advertisements_set_data(adv_data_len, (uint8_t*)adv_data);
            gap_advertisements_enable(1);
            break;

        case ATT_EVENT_CONNECTED: {
            hci_con_handle_t handle = att_event_connected_get_handle(packet);
            client_t *c = client_find(HCI_CON_HANDLE_INVALID);  // first free slot
            if (c == NULL) {
                // Shouldn't happen: advertising is off when full. Drop the extra phone.
                dprintf("[BLE] Connection 0x%04x rejected, no free slot\n", handle);
                gap_disconnect(handle);
                break;
            }
            c->con_handle = handle;
            c->notify_enabled = false;
            c->send_pending = false;
            dprintf("[BLE] Connected 0x%04x (%d/%d phones)\n", handle, clients_connected(), MAX_CLIENTS);
            give_lone_phone_everything();
            update_advertising();
            break;
        }

        case HCI_EVENT_DISCONNECTION_COMPLETE: {
            hci_con_handle_t handle = hci_event_disconnection_complete_get_connection_handle(packet);
            client_t *c = client_find(handle);
            // This event reaches packet_handler twice; only the first one still finds the phone's slot.
            if (c == NULL) break;
            release_all_fields(c);
            c->con_handle = HCI_CON_HANDLE_INVALID;
            c->notify_enabled = false;
            c->send_pending = false;
            dprintf("[BLE] Disconnected 0x%04x (%d/%d phones)\n", handle, clients_connected(), MAX_CLIENTS);
            give_lone_phone_everything();
            notify_all_clients();  // the remaining phone's ownership changed
            update_advertising();
            break;
        }

        default:
            break;
    }
}

static uint16_t att_read_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
                                   uint16_t offset, uint8_t *buffer, uint16_t buffer_size) {
    if (att_handle == ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef1_01_VALUE_HANDLE) {
        client_t *c = client_find(connection_handle);
        build_status_payload(c != NULL ? client_slot(c) : -1);
        return att_read_callback_handle_blob(status_payload, sizeof(status_payload),
                                             offset, buffer, buffer_size);
    }

    // Firmware version (FIRMWARE_VERSION from CMakeLists.txt), read by the app on connect.
    if (att_handle == ATT_CHARACTERISTIC_ORG_BLUETOOTH_CHARACTERISTIC_FIRMWARE_REVISION_STRING_01_VALUE_HANDLE) {
        return att_read_callback_handle_blob((const uint8_t *)FIRMWARE_VERSION, strlen(FIRMWARE_VERSION),
                                             offset, buffer, buffer_size);
    }

    return 0;
}

static int att_write_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
                               uint16_t transaction_mode, uint16_t offset,
                               uint8_t *buffer, uint16_t buffer_size) {
    UNUSED(transaction_mode);
    UNUSED(offset);

    if (att_handle == ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef1_01_CLIENT_CONFIGURATION_HANDLE) {
        client_t *c = client_find(connection_handle);
        if (c == NULL) return 0;
        c->notify_enabled =
            little_endian_read_16(buffer, 0) ==
            GATT_CLIENT_CHARACTERISTICS_CONFIGURATION_NOTIFICATION;
        dprintf("[BLE] 0x%04x notifications %s\n", connection_handle,
                c->notify_enabled ? "enabled" : "disabled");

        if (c->notify_enabled) {
            notify_all_clients();
        }
        return 0;
    }

    if (att_handle == ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef2_01_VALUE_HANDLE) {
        // 8-byte BLE command: FF mask flag sail rudder jib jib_side EE
        // The mask is the phone's full claim set. For each field:
        //   bit set, field free or already ours -> claim it and apply the value
        //   bit set, other phone owns it        -> refuse, value ignored
        //   bit clear, field was ours           -> release it (value kept),
        //                                          unless this is the only phone
        //                                          (see give_lone_phone_everything)
        if (buffer_size != CMD_LEN || buffer[0] != 0xFF || buffer[CMD_LEN - 1] != 0xEE) {
            dprintf("[BLE] 0x%04x bad cmd len=%u\n", connection_handle, buffer_size);
            return 0;
        }
        client_t *c = client_find(connection_handle);
        if (c == NULL) return 0;
        int slot = client_slot(c);

        uint8_t mask = buffer[1];
        bool alone = clients_connected() == 1;
        uint8_t applied = 0;
        uint8_t refused = 0;
        bool changed = false;
        for (int f = 0; f < NUM_FIELDS; f++) {
            uint8_t bit = 1u << f;
            if (mask & bit) {
                if (field_owner[f] == OWNER_NONE) {
                    field_owner[f] = slot;
                    dprintf("[Claim] 0x%04x claimed %s\n", connection_handle, field_name[f]);
                }
                if (field_owner[f] == slot) {
                    if (*field_value[f] != buffer[2 + f]) changed = true;
                    *field_value[f] = buffer[2 + f];
                    applied |= bit;
                } else {
                    refused |= bit;
                }
            } else if (field_owner[f] == slot && !alone) {
                field_owner[f] = OWNER_NONE;
                dprintf("[Claim] 0x%04x released %s\n", connection_handle, field_name[f]);
            }
        }
        dprintf("[BLE] 0x%04x cmd mask=0x%02x refused=0x%02x flag=%u sail=%u rudder=%u jib=%u side=%u\n",
                connection_handle, mask, refused, radio_flag, sail_cmd, rudder_cmd, jib_cmd, jib_side_cmd);
        // Nothing goes to the boat until a phone has actually set something. The
        // first command is sent even if it matches the defaults, so the boat gets
        // the Pico's full state once; after that, only changes are sent.
        if (applied != 0 && (changed || !first_command_received)) {
            first_command_received = true;
            xbee_request_send();
        }

        notify_all_clients();
        return 0;
    }

    return 0;
}


static volatile bool key_pressed;
void key_pressed_func(void *param) {
    int key = getchar_timeout_us(0);
    if (key == 's' || key == 'S') {
        key_pressed = true;
    }
}

int main() {
    stdio_init_all();
    xbee_init();

restart:
    if (cyw43_arch_init()) {
        dprintf("failed to initialise cyw43_arch\n");
        return -1;
    }

    dprintf("Press the \"S\" key to Stop bluetooth\n");
    stdio_set_chars_available_callback(key_pressed_func, NULL);

    clients_init();
    gap_set_max_number_peripheral_connections(MAX_CLIENTS);
    l2cap_init();
    sm_init();
    sm_set_io_capabilities(IO_CAPABILITY_NO_INPUT_NO_OUTPUT);
    sm_set_authentication_requirements(0);

    att_server_init(profile_data, att_read_callback, att_write_callback);

    hci_event_callback_registration.callback = &packet_handler;
    hci_add_event_handler(&hci_event_callback_registration);

    att_server_register_packet_handler(packet_handler);

    status_refresh_timer.process = &status_refresh_handler;
    btstack_run_loop_set_timer(&status_refresh_timer, STATUS_REFRESH_PERIOD_MS);
    btstack_run_loop_add_timer(&status_refresh_timer);

    xbee_poll_timer.process = &xbee_poll_handler;
    btstack_run_loop_set_timer(&xbee_poll_timer, XBEE_POLL_PERIOD_MS);
    btstack_run_loop_add_timer(&xbee_poll_timer);

    hci_power_control(HCI_POWER_ON);

    key_pressed = false;
    while(!key_pressed) {
        async_context_poll(cyw43_arch_async_context());
        async_context_wait_for_work_until(cyw43_arch_async_context(), at_the_end_of_time);
    }

    cyw43_arch_deinit();

    dprintf("Press the \"S\" key to Start bluetooth\n");
    key_pressed = false;
    while(!key_pressed) {
        sleep_ms(1000);
    }
    goto restart;
    return 0;
}
