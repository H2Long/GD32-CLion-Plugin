#ifndef BOARD_H
#define BOARD_H

/* Example wiring only: change these to match your future board's schematic.
 * PC13 is a low-drive pin: use a low-current LED + resistor, or a buffer.
 * PA13/PA14 are reserved for SWD and must not be used as the LED pin. */
#define BOARD_LED_CLOCK RCU_GPIOC
#define BOARD_LED_PORT GPIOC
#define BOARD_LED_PIN GPIO_PIN_13
#define BOARD_LED_ACTIVE_LOW 1

#endif
