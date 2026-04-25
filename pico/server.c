#include <stdio.h>
#include "btstack_config.h"
#include "btstack.h"
#include "pico/cyw43_arch.h"
#include "pico/btstack_cyw43.h"
#include "pico/stdlib.h"
#include "hardware/uart.h"
#include "hardware/gpio.h"
#include "boat_ctrl.h"

#define HEARTBEAT_PERIOD_MS 1000
#define APP_AD_FLAGS 0x06

#define XBEE_UART        uart1
#define XBEE_BAUD_RATE   9600
#define XBEE_TX_PIN      4       
#define XBEE_RX_PIN      5       
#define XBEE_BUF_SIZE    256

// Vals to/from controller
int le_notification_enabled;
hci_con_handle_t con_handle;

static volatile uint16_t sail_angle   = 0;   // Pico -> Android reported sail state
static volatile uint16_t rudder_angle = 0;   // Pico -> Android reported rudder state

static volatile uint16_t sail_cmd     = 0;   // Android -> Pico command
static volatile uint16_t rudder_cmd   = 0;   // Android -> Pico command

static uint8_t status_payload[4];

// Builds the status payload (believe it or not)
static void build_status_payload(void) {
    little_endian_store_16(status_payload, 0, sail_angle);
    little_endian_store_16(status_payload, 2, rudder_angle);
}

static void debug_print_bytes(const char *label, const uint8_t *data, uint16_t len) {
    printf("%s (%u bytes)\n", label, len);

    printf("  HEX: ");
    for (uint16_t i = 0; i < len; i++) {
        printf("%02X ", data[i]);
    }
    printf("\n");

    printf("  DEC: ");
    for (uint16_t i = 0; i < len; i++) {
        printf("%u ", data[i]);
    }
    printf("\n");
}

// fixed woo
static void debug_print_command_packet(const uint8_t *data, uint16_t len) {
    debug_print_bytes("[BLE] Received command packet", data, len);

    if (len >= 4) {
        uint16_t parsed_sail   = little_endian_read_16(data, 0);
        uint16_t parsed_rudder = little_endian_read_16(data, 2);

        printf("  Parsed:\n");
        printf("    sail   = %u\n", parsed_sail);
        printf("    rudder = %u\n", parsed_rudder);
    } else {
        printf("  Parsed: packet too short for sail/rudder pair\n");
    }
}

static void debug_print_status_packet(void) {
    build_status_payload();
    debug_print_bytes("[BLE] Outgoing status packet", status_payload, sizeof(status_payload));
    printf("  Parsed:\n");
    printf("    sail_angle   = %u\n", sail_angle);
    printf("    rudder_angle = %u\n", rudder_angle);
}

static uint8_t adv_data[] = {
    0x02, BLUETOOTH_DATA_TYPE_FLAGS, APP_AD_FLAGS,
    0x0A, BLUETOOTH_DATA_TYPE_COMPLETE_LOCAL_NAME, 'b','o','a','t','_','c','t','r','l',
};
static const uint8_t adv_data_len = sizeof(adv_data);

static btstack_timer_source_t heartbeat;
static btstack_packet_callback_registration_t hci_event_callback_registration;

static uint8_t xbee_rx_buf[XBEE_BUF_SIZE];

static void xbee_init(void) {
    uart_init(XBEE_UART, XBEE_BAUD_RATE);
    gpio_set_function(XBEE_TX_PIN, GPIO_FUNC_UART);
    gpio_set_function(XBEE_RX_PIN, GPIO_FUNC_UART);
    uart_set_hw_flow(XBEE_UART, false, false);
    uart_set_format(XBEE_UART, 8, 1, UART_PARITY_NONE);
    printf("[XBee] UART1 initialized at %d baud\n", XBEE_BAUD_RATE);
}

static int xbee_read_packet(uint8_t *buf, size_t max_len) {
    int count = 0;
    while (count < (int)max_len && uart_is_readable(XBEE_UART)) {
        buf[count++] = uart_getc(XBEE_UART);
    }
    return count;
}

static void update_rudder_angle(uint16_t degrees) {
    rudder_angle = degrees % 360;
    printf("[Rudder] Angle: %u degrees\n", rudder_angle);
}

static void xbee_poll(void) {
    int len = xbee_read_packet(xbee_rx_buf, XBEE_BUF_SIZE);
    if (len < 4) return;

    // Check transparent-mode frame: [0xAA][angle_lo][angle_hi][0xFF]
    if (xbee_rx_buf[0] != 0xAA || xbee_rx_buf[len - 1] != 0xFF) {
        printf("[XBee] Bad frame (start=0x%02X end=0x%02X), discarding\n",
               xbee_rx_buf[0], xbee_rx_buf[len - 1]);
        return;
    }

    uint16_t parsed_angle = (uint16_t)(xbee_rx_buf[1]) | ((uint16_t)(xbee_rx_buf[2]) << 8);
    printf("[XBee] Received angle: %u\n", parsed_angle);
    update_rudder_angle(parsed_angle);

    if (le_notification_enabled) {
        att_server_request_can_send_now_event(con_handle);
    }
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
            printf("BTstack up and running on %s.\n", bd_addr_to_str(local_addr));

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

        case HCI_EVENT_DISCONNECTION_COMPLETE:
            le_notification_enabled = 0;
            gap_advertisements_enable(1);
            break;

        case ATT_EVENT_CAN_SEND_NOW:
            if (le_notification_enabled) {
                build_status_payload();
                debug_print_status_packet();
                att_server_notify(con_handle,
                    ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef1_01_VALUE_HANDLE,
                    status_payload, sizeof(status_payload));
            }
            break;

        default:
            break;
    }
}

// Handles reads from the status characteristic. Builds the payload on demand.
static uint16_t att_read_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
                                   uint16_t offset, uint8_t *buffer, uint16_t buffer_size) {
    UNUSED(connection_handle);

    if (att_handle == ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef1_01_VALUE_HANDLE) {
        build_status_payload();
        return att_read_callback_handle_blob(status_payload, sizeof(status_payload),
                                             offset, buffer, buffer_size);
    }

    return 0;
}

static void xbee_send_command(uint16_t sail, uint16_t rudder) {
    uint8_t frame[6];
    frame[0] = 0xAA;
    frame[1] = sail & 0xFF;
    frame[2] = (sail >> 8) & 0xFF;
    frame[3] = rudder & 0xFF;
    frame[4] = (rudder >> 8) & 0xFF;
    frame[5] = 0xFF;
    uart_write_blocking(XBEE_UART, frame, sizeof(frame));
}

static int att_write_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
                               uint16_t transaction_mode, uint16_t offset,
                               uint8_t *buffer, uint16_t buffer_size) {
    UNUSED(transaction_mode);
    UNUSED(offset);

    // Android enables/disables notifications on the status characteristic
    if (att_handle == ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef1_01_CLIENT_CONFIGURATION_HANDLE) {
        le_notification_enabled =
            little_endian_read_16(buffer, 0) ==
            GATT_CLIENT_CHARACTERISTICS_CONFIGURATION_NOTIFICATION;

        con_handle = connection_handle;

        printf("[BLE] Notifications %s\n", le_notification_enabled ? "enabled" : "disabled");

        if (le_notification_enabled) {
            att_server_request_can_send_now_event(con_handle);
        }
        return 0;
    }

    // Android writes sail/rudder command packet here
    if (att_handle == ATT_CHARACTERISTIC_12345678_1234_5678_1234_56789abcdef2_01_VALUE_HANDLE) {
        debug_print_command_packet(buffer, buffer_size);

        if (buffer_size >= 4) {
            sail_cmd   = little_endian_read_16(buffer, 0);
            rudder_cmd = little_endian_read_16(buffer, 2);

            printf("[BLE] Formatted command: sail_cmd=%u rudder_cmd=%u\n", sail_cmd, rudder_cmd);

            xbee_send_command(sail_cmd, rudder_cmd);

            sail_angle   = sail_cmd;
            rudder_angle = rudder_cmd;

            if (le_notification_enabled) {
                att_server_request_can_send_now_event(con_handle);
            }
        } else {
            printf("[BLE] Command write too short: %u bytes\n", buffer_size);
        }
        return 0;
    }

    return 0;
}

static void heartbeat_handler(struct btstack_timer_source *ts) {
    static uint32_t counter = 0;
    counter++;

    xbee_poll();

    if (counter % 10 == 0) {
        if (le_notification_enabled) {
            att_server_request_can_send_now_event(con_handle);
        }
    }

    static int led_on = true;
    led_on = !led_on;
    cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, led_on);

    btstack_run_loop_set_timer(ts, HEARTBEAT_PERIOD_MS);
    btstack_run_loop_add_timer(ts);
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
        printf("failed to initialise cyw43_arch\n");
        return -1;
    }

    printf("Press the \"S\" key to Stop bluetooth\n");
    stdio_set_chars_available_callback(key_pressed_func, NULL);

    l2cap_init();
    sm_init();
    sm_set_io_capabilities(IO_CAPABILITY_NO_INPUT_NO_OUTPUT);
    sm_set_authentication_requirements(0);

    att_server_init(profile_data, att_read_callback, att_write_callback);

    hci_event_callback_registration.callback = &packet_handler;
    hci_add_event_handler(&hci_event_callback_registration);

    att_server_register_packet_handler(packet_handler);

    heartbeat.process = &heartbeat_handler;
    btstack_run_loop_set_timer(&heartbeat, HEARTBEAT_PERIOD_MS);
    btstack_run_loop_add_timer(&heartbeat);

    hci_power_control(HCI_POWER_ON);

    key_pressed = false;
    while(!key_pressed) {
        async_context_poll(cyw43_arch_async_context());
        async_context_wait_for_work_until(cyw43_arch_async_context(), at_the_end_of_time);
    }

    cyw43_arch_deinit();

    printf("Press the \"S\" key to Start bluetooth\n");
    key_pressed = false;
    while(!key_pressed) {
        sleep_ms(1000);
    }
    goto restart;
    return 0;
}