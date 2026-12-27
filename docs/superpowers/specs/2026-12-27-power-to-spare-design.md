# Power to spare: is this a good moment to start a machine?

> **Changed on 27 December 2026, after 1.4.0:** Koen replaced the card by a color behind the drawing (green, grey, red,
> with the limit both ways) and a short line below it. The first screen of the phone app no longer mentions manual mode.
> [docs/power-to-spare.md](../../power-to-spare.md) says how it is now.

## Why
Someone opens the app and wants to know at once whether to start the laundry or the dishwasher now,
because the sun gives enough power to run it.

## What people see
A card at the top of the web app's Home page and of the Android app's Overview, for every user:

| Case | Text | Look |
|---|---|---|
| enough | "Good time to start a machine", "2.4 kW of solar power to spare" | green, with an icon |
| not enough | "Not enough solar power to spare" | grey |
| unknown | "Unknown whether there is solar power to spare" | grey |

In Dutch and English. The words carry the meaning, not only the colour. Without solar panels there is no card.

## The first screen of the Android app
Koen asked to rethink it: the details of the devices move elsewhere, and the drawing gets one box for all heat
pumps and one for all chargers. The web app's Home page already looks like that and only gets the card.

From top to bottom, meant to fit on one phone screen without scrolling:
1. The card.
2. The drawing: solar above, grid - home - battery in the middle, charger and heat pump below. A box is only
   there when the house has such a device. Home stays the use of the whole house, charger and heat pump included,
   as on the web page.

Proposals, which Koen can still change:
- **Tabs: Overview, Charger, Devices.** Devices replaces Heat Pump, which shows nothing but the heat pump's status.
  It has the list that was on the first screen, with every device, its state and its power.
- **Problems stay visible.** With the list gone, a box says "Offline" in red when its device doesn't answer, or names
  the inverter that doesn't. Tapping a box opens the Charger tab for the charger, and Devices for the others.
- **The automatic/manual switch moves to the top of Devices**, still for admins only. It is on every tab now and takes
  the best place on the first screen. In manual mode, admins see one line about it on the Overview, which opens Devices.
- The hint to sign in stays on all tabs.

The server handles one charger and one heat pump today. The boxes show the totals it sends, so they stay right if
that changes.

## What counts as to spare
Solar power minus what the house uses, where these don't count as use, because they can give way:
- what goes into the battery
- what the heat pump uses while it stores solar heat
- what goes into the car while it charges on solar

So: `battery + stored heat + car on solar - grid`, in the usual signs. A discharging battery lowers it.
A car on a fixed current counts as use: someone asked for that power. So does a heat pump that isn't storing.

Consequence, chosen by Koen: a machine started on a green card can slow the car down, or stop its charging
when less than half of its minimum is left for 5 minutes. The order car, battery, heat doesn't change.

## How
- The server works it out in every control cycle, in automatic and in manual mode. It only reads; it steers nothing.
- Shown is the average of the last 5 minutes, compared with the limit, so a cloud or a kettle doesn't flip the card.
- Unknown without a grid, solar or battery reading for 30 seconds, and in the first minute after a start.
  A missing charger or heat pump reading counts as 0: the answer can then only be too low.
- The limit is a setting, `spareFromWatts`, 1000 by default, on the Configuration page and applied live.
- It goes out as a new field of the status, which both apps already receive. That includes `/status-ws`, which is
  open on purpose; the number can nearly be derived from what is in there already. Installed apps skip the field,
  and a new app hides the card when an older server doesn't send it.

## Approaches
1. **The server works it out (picked).** One answer for both apps, right from the moment the app opens. Needs a server
   update and a new Android version.
2. Each app works it out from the readings. The rule exists twice, and an app that was just opened has no
   last 5 minutes to average.
3. Ask ClickHouse for the last minutes. Doesn't work without the history, and it doesn't know what was solar charging.

For what counts as to spare, Koen chose to include the car, over export only, and over battery and heat only.

## Not included
Predicting whether the sun lasts for the whole programme, notifications, and starting machines.

## Tests
The rule and the average on the server, a run in `SimulatedHouseTest`, the wire format, and the card's
three cases in both apps. On Android also the boxes, an offline device, tapping a box, and the switch on Devices.
