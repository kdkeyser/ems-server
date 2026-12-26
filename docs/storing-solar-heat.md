# Storing solar power as hot water

When solar power is left over, the EMS can ask the heat pump to heat the hot water further than needed at
that moment. It is off until an admin turns it on. The EMS never switches the heat pump off.

## Turning it on

1. On the heat pump's own display, in the Daikin HomeHub menu under Modbus:
   - **Smart Grid support:** Modbus control. Otherwise the requests are probably ignored.
   - **Allow electrical heaters:** No. They use far more power for the same heat.
   - **Enable room buffering:** No, unless a Daikin room thermostat controls the heating.
   - The field settings `[E-05]` and `[E-06]` must be 1 (hot water, with a tank).
2. On the Configuration page, change the heat pump and turn on **Store left-over solar power as hot water**.

## When it happens

- **It starts** when the home battery is at least 90% full and at least 2000 W (adjustable) has been left over
  for 5 minutes. That is what the heat pump could use without importing: a car charging on solar goes first.
- **Meanwhile** the power limit follows the sun, but stays at least half of the starting value.
- **It stops** after 5 minutes with less than half the starting value, or at once when the battery drops below 80%.
- **Without a home battery** only the left-over power counts.
- **Never** in manual mode, with the strategy "Battery only", or while the grid meter or battery can't be read.

After each start of the compressor Daikin allows up to 4.5 kW for 15 minutes, whatever the limit. The battery
or the grid covers the difference.

Home shows "storing heat" under the heat pump. That is what the EMS asked for, not what the heat pump confirmed. If the heat pump's
power doesn't rise, the water may already be at its highest temperature, or the HomeHub ignores the request.

Decisions: `ems/HeatStorage.kt`. Registers: `devices/smartConsumer/DaikinHomeHub.kt`, from Daikin's installer
reference guide 4P744838-1E, 9.2 and 9.3.
