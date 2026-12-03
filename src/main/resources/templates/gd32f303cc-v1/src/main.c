#include "gd32f30x.h"
#include "board.h"

/* Inspect these in GDB. They also exercise .data and .bss initialization. */
volatile uint32_t g_boot_marker = 0x303CC001U;
volatile uint32_t g_milliseconds;
volatile uint32_t g_heartbeat;

void SysTick_Handler(void)
{
    ++g_milliseconds;
}

static void led_write(uint32_t on)
{
    const uint32_t high = BOARD_LED_ACTIVE_LOW ? !on : on;
    gpio_bit_write(BOARD_LED_PORT, BOARD_LED_PIN, high ? SET : RESET);
}

int main(void)
{
    if (g_boot_marker != 0x303CC001U) {
        while (1) {
            __WFI();
        }
    }
    SystemCoreClockUpdate();
    rcu_periph_clock_enable(BOARD_LED_CLOCK);
    led_write(0U);
    gpio_init(BOARD_LED_PORT, GPIO_MODE_OUT_PP, GPIO_OSPEED_2MHZ, BOARD_LED_PIN);

    if (SysTick_Config(SystemCoreClock / 1000U) != 0U) {
        while (1) {
            __WFI();
        }
    }

    uint32_t last_toggle = 0U;
    while (1) {
        const uint32_t now = g_milliseconds;
        if ((uint32_t)(now - last_toggle) >= 500U) {
            last_toggle = now;
            ++g_heartbeat;
            led_write(g_heartbeat & 1U);
        }
        __WFI();
    }
}
