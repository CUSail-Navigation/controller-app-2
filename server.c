// #include <stdio.h>
// #include "btstack.h"
// #include "pico/cyw43_arch.h"
// #include "pico/btstack_cyw43.h"
// #include "pico/stdlib.h"
// #include "temp_sensor.h"

// #define XBEE_UART        uart1
// #define XBEE_BAUD_RATE   9600
// #define XBEE_TX_PIN      4       // actual GPIO pin 
// #define XBEE_RX_PIN      5       // actual GPIO pin 
// #define XBEE_BUF_SIZE    256

// #define HEARTBEAT_PERIOD_MS 1000 // delete lwk
// #define APP_AD_FLAGS 0x06

// static uint8_t adv_data[] = {
//     0x02, BLUETOOTH_DATA_TYPE_FLAGS, APP_AD_FLAGS,
//     0x09, BLUETOOTH_DATA_TYPE_COMPLETE_LOCAL_NAME, 'b','o','a','t','_','c','t','r','l',
//     0x03, BLUETOOTH_DATA_TYPE_COMPLETE_LIST_OF_16_BIT_SERVICE_CLASS_UUIDS, 0x1a, 0x18,
// };
// static const uint8_t adv_data_len = sizeof(adv_data);

// int le_notification_enabled;
// hci_con_handle_t con_handle;
// static uint8_t peripheral_data[2] = {0x00, 0x00};
// static btstack_timer_source_t heartbeat;
// static btstack_packet_callback_registration_t hci_event_callback_registration;

// extern uint8_t const profile_data[];

// static void update_peripheral_data(void) {
//     peripheral_data[0]++;
//     peripheral_data[1] = ~peripheral_data[0];
//     printf("Peripheral data: 0x%02X 0x%02X\n", peripheral_data[0], peripheral_data[1]);
// }

// static void packet_handler(uint8_t packet_type, uint16_t channel, uint8_t *packet, uint16_t size) {
//     UNUSED(size);
//     UNUSED(channel);
//     bd_addr_t local_addr;
//     if (packet_type != HCI_EVENT_PACKET) return;

//     uint8_t event_type = hci_event_packet_get_type(packet);
//     switch(event_type){
//         case BTSTACK_EVENT_STATE:
//             if (btstack_event_state_get_state(packet) != HCI_STATE_WORKING) return;
//             gap_local_bd_addr(local_addr);
//             printf("BTstack up and running on %s.\n", bd_addr_to_str(local_addr));

//             uint16_t adv_int_min = 800;
//             uint16_t adv_int_max = 800;
//             uint8_t adv_type = 0;
//             bd_addr_t null_addr;
//             memset(null_addr, 0, 6);
//             gap_advertisements_set_params(adv_int_min, adv_int_max, adv_type, 0, null_addr, 0x07, 0x00);
//             assert(adv_data_len <= 31);
//             gap_advertisements_set_data(adv_data_len, (uint8_t*)adv_data);
//             gap_advertisements_enable(1);
//             break;

//         case HCI_EVENT_DISCONNECTION_COMPLETE:
//             le_notification_enabled = 0;
//             gap_advertisements_enable(1);
//             break;

//         case ATT_EVENT_CAN_SEND_NOW:
//             att_server_notify(con_handle,
//                 ATT_CHARACTERISTIC_ORG_BLUETOOTH_CHARACTERISTIC_TEMPERATURE_01_VALUE_HANDLE,
//                 peripheral_data, sizeof(peripheral_data));
//             break;

//         default:
//             break;
//     }
// }

// static uint16_t att_read_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
//                                    uint16_t offset, uint8_t *buffer, uint16_t buffer_size) {
//     UNUSED(connection_handle);
//     if (att_handle == ATT_CHARACTERISTIC_ORG_BLUETOOTH_CHARACTERISTIC_TEMPERATURE_01_VALUE_HANDLE) {
//         return att_read_callback_handle_blob(peripheral_data, sizeof(peripheral_data),
//                                              offset, buffer, buffer_size);
//     }
//     return 0;
// }

// static int att_write_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
//                                uint16_t transaction_mode, uint16_t offset,
//                                uint8_t *buffer, uint16_t buffer_size) {
//     UNUSED(transaction_mode);
//     UNUSED(offset);
//     UNUSED(buffer_size);

//     if (att_handle != ATT_CHARACTERISTIC_ORG_BLUETOOTH_CHARACTERISTIC_TEMPERATURE_01_CLIENT_CONFIGURATION_HANDLE) return 0;
//     le_notification_enabled = little_endian_read_16(buffer, 0) == GATT_CLIENT_CHARACTERISTICS_CONFIGURATION_NOTIFICATION;
//     con_handle = connection_handle;
//     if (le_notification_enabled) {
//         att_server_request_can_send_now_event(con_handle);
//     }
//     return 0;
// }

// static void heartbeat_handler(struct btstack_timer_source *ts) {
//     static uint32_t counter = 0;
//     counter++;

//     if (counter % 10 == 0) {
//         update_peripheral_data();
//         if (le_notification_enabled) {
//             att_server_request_can_send_now_event(con_handle);
//         }
//     }

//     static int led_on = true;
//     led_on = !led_on;
//     cyw43_arch_gpio_put(CYW43_WL_GPIO_LED_PIN, led_on);

//     btstack_run_loop_set_timer(ts, HEARTBEAT_PERIOD_MS);
//     btstack_run_loop_add_timer(ts);
// }

// static volatile bool key_pressed;
// void key_pressed_func(void *param) {
//     int key = getchar_timeout_us(0);
//     if (key == 's' || key == 'S') {
//         key_pressed = true;
//     }
// }

// // Xbee stuff
// static uint8_t xbee_rx_buf[XBEE_BUF_SIZE];

// static void xbee_init(void) {
//     // uart_init(XBEE_UART, XBEE_BAUD_RATE);
//     // gpio_set_function(XBEE_TX_PIN, GPIO_FUNC_UART);
//     // gpio_set_function(XBEE_RX_PIN, GPIO_FUNC_UART);
//     printf("[XBee] Init stubbed — replace with uart_init() when ready\n");
// }

// static int xbee_read_packet(uint8_t *buf, size_t max_len) {
//     // Add UART read logic
//     // DUMMY: simulate a 4-byte packet arriving every call
//     static uint8_t dummy_counter = 0;
//     if (max_len < 4) return 0;
//     buf[0] = 0xAA;               // these are all place holders adjust later
//     buf[1] = dummy_counter++;    // fake sequence number
//     buf[2] = 0x01;               // fake command byte
//     buf[3] = 0xFF;               // fake end byte
//     return 4;                    // fake 4 bytes received
// }

// static void xbee_poll(void) {
//     int len = xbee_read_packet(xbee_rx_buf, XBEE_BUF_SIZE);
//     if (len > 0) {
//         printf("[XBee] Received %d byte packet: ", len);
//         for (int i = 0; i < len; i++) {
//             printf("0x%02X ", xbee_rx_buf[i]);
//         }
//         printf("\n");

//         // peripheral_data[0] = xbee_rx_buf[1];  // map sequence to BLE data
//         // peripheral_data[1] = xbee_rx_buf[2];  // map command to BLE data
//     }
// }

// int main() {
//     stdio_init_all();

// restart:
//     if (cyw43_arch_init()) {
//         printf("failed to initialise cyw43_arch\n");
//         return -1;
//     }

//     printf("Press the \"S\" key to Stop bluetooth\n");
//     stdio_set_chars_available_callback(key_pressed_func, NULL);

//     l2cap_init();
//     sm_init();
//     sm_set_io_capabilities(IO_CAPABILITY_NO_INPUT_NO_OUTPUT);
//     sm_set_authentication_requirements(0);

//     att_server_init(profile_data, att_read_callback, att_write_callback);

//     hci_event_callback_registration.callback = &packet_handler;
//     hci_add_event_handler(&hci_event_callback_registration);

//     att_server_register_packet_handler(packet_handler);

//     heartbeat.process = &heartbeat_handler;
//     btstack_run_loop_set_timer(&heartbeat, HEARTBEAT_PERIOD_MS);
//     btstack_run_loop_add_timer(&heartbeat);

//     hci_power_control(HCI_POWER_ON);

//     key_pressed = false;
//     while(!key_pressed) {
//         async_context_poll(cyw43_arch_async_context());
//         async_context_wait_for_work_until(cyw43_arch_async_context(), at_the_end_of_time);
//     }

//     cyw43_arch_deinit();

//     printf("Press the \"S\" key to Start bluetooth\n");
//     key_pressed = false;
//     while(!key_pressed) {
//         sleep_ms(1000);
//     }
//     goto restart;
//     return 0;
// }

#include <stdio.h>
#include "btstack.h"
#include "pico/cyw43_arch.h"
#include "pico/btstack_cyw43.h"
#include "pico/stdlib.h"
#include "temp_sensor.h"

#define HEARTBEAT_PERIOD_MS 1000
#define APP_AD_FLAGS 0x06

// --- XBee UART config (fill in your actual pins/UART) ---
#define XBEE_UART        uart1
#define XBEE_BAUD_RATE   9600
#define XBEE_TX_PIN      4       // TODO: set your actual TX GPIO pin
#define XBEE_RX_PIN      5       // TODO: set your actual RX GPIO pin
#define XBEE_BUF_SIZE    256

static uint8_t adv_data[] = {
    0x02, BLUETOOTH_DATA_TYPE_FLAGS, APP_AD_FLAGS,
    0x09, BLUETOOTH_DATA_TYPE_COMPLETE_LOCAL_NAME, 'b','o','a','t','_','c','t','r','l',
    0x03, BLUETOOTH_DATA_TYPE_COMPLETE_LIST_OF_16_BIT_SERVICE_CLASS_UUIDS, 0x1a, 0x18,
};
static const uint8_t adv_data_len = sizeof(adv_data);

int le_notification_enabled;
hci_con_handle_t con_handle;
static uint16_t rudder_angle = 0;  // degrees, 0-359
static btstack_timer_source_t heartbeat;
static btstack_packet_callback_registration_t hci_event_callback_registration;

extern uint8_t const profile_data[];

// --- XBee stub ---
static uint8_t xbee_rx_buf[XBEE_BUF_SIZE];

static void xbee_init(void) {
    // TODO: uncomment and fill in when real XBee is connected
    // uart_init(XBEE_UART, XBEE_BAUD_RATE);
    // gpio_set_function(XBEE_TX_PIN, GPIO_FUNC_UART);
    // gpio_set_function(XBEE_RX_PIN, GPIO_FUNC_UART);
    printf("[XBee] Init stubbed — replace with uart_init() when ready\n");
}

static int xbee_read_packet(uint8_t *buf, size_t max_len) {
    // TODO: replace this entire block with real UART read logic, e.g.:
    // int i = 0;
    // while (uart_is_readable(XBEE_UART) && i < max_len) {
    //     buf[i++] = uart_getc(XBEE_UART);
    // }
    // return i;

    // DUMMY: simulate a 4-byte packet arriving every call
    static uint8_t dummy_counter = 0;
    if (max_len < 4) return 0;
    buf[0] = 0xAA;                          // fake start byte
    buf[1] = dummy_counter++;               // fake angle low byte (0-255)
    buf[2] = 0x00;                          // fake angle high byte
    buf[3] = 0xFF;                          // fake end byte
    return 4;
}

static void update_rudder_angle(uint16_t degrees) {
    rudder_angle = degrees % 360;
    printf("[Rudder] Angle: %u degrees\n", rudder_angle);
}

static void xbee_poll(void) {
    int len = xbee_read_packet(xbee_rx_buf, XBEE_BUF_SIZE);
    if (len > 0) {
        printf("[XBee] Received %d byte packet: ", len);
        for (int i = 0; i < len; i++) {
            printf("0x%02X ", xbee_rx_buf[i]);
        }
        printf("\n");

        // TODO: replace with your real XBee packet parsing
        // Assumes bytes [1] and [2] carry a uint16 angle little-endian
        if (len >= 3) {
            uint16_t parsed_angle = (uint16_t)(xbee_rx_buf[1]) | ((uint16_t)(xbee_rx_buf[2]) << 8);
            update_rudder_angle(parsed_angle);

            if (le_notification_enabled) {
                att_server_request_can_send_now_event(con_handle);
            }
        }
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
            att_server_notify(con_handle,
                ATT_CHARACTERISTIC_ORG_BLUETOOTH_CHARACTERISTIC_TEMPERATURE_01_VALUE_HANDLE,
                (uint8_t*)&rudder_angle, sizeof(rudder_angle));
            break;

        default:
            break;
    }
}

static uint16_t att_read_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
                                   uint16_t offset, uint8_t *buffer, uint16_t buffer_size) {
    UNUSED(connection_handle);
    if (att_handle == ATT_CHARACTERISTIC_ORG_BLUETOOTH_CHARACTERISTIC_TEMPERATURE_01_VALUE_HANDLE) {
        return att_read_callback_handle_blob((const uint8_t*)&rudder_angle, sizeof(rudder_angle),
                                             offset, buffer, buffer_size);
    }
    return 0;
}

static int att_write_callback(hci_con_handle_t connection_handle, uint16_t att_handle,
                               uint16_t transaction_mode, uint16_t offset,
                               uint8_t *buffer, uint16_t buffer_size) {
    UNUSED(transaction_mode);
    UNUSED(offset);
    UNUSED(buffer_size);

    if (att_handle != ATT_CHARACTERISTIC_ORG_BLUETOOTH_CHARACTERISTIC_TEMPERATURE_01_CLIENT_CONFIGURATION_HANDLE) return 0;
    le_notification_enabled = little_endian_read_16(buffer, 0) == GATT_CLIENT_CHARACTERISTICS_CONFIGURATION_NOTIFICATION;
    con_handle = connection_handle;
    if (le_notification_enabled) {
        att_server_request_can_send_now_event(con_handle);
    }
    return 0;
}

static void heartbeat_handler(struct btstack_timer_source *ts) {
    static uint32_t counter = 0;
    counter++;

    xbee_poll();  // poll XBee every 1s, drives rudder_angle

    if (counter % 10 == 0) {
        // No update_peripheral_data() — XBee drives rudder_angle via xbee_poll()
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