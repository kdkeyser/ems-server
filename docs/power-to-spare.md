# Power to spare: a good moment to start a machine?

On the first screen of the web app and of the phone app, the color behind the drawing tells whether there is
enough solar power to start the laundry or the dishwasher now. A line below the drawing says the same in words.

| Color | Level | When |
|---|---|---|
| green | `excess` | at least 1000 W more solar power than use |
| grey | `balanced` | less than 1000 W either way |
| red | `short` | at least 1000 W more use than solar power |
| none, only an outline | unknown | see below; also without a connection to the server |

The server decides, so both apps always agree (`ems/SparePower.kt`).

## What counts
Solar power minus what the house uses. Three things don't count as use, because they give way to a machine:
what goes into the battery, the heat pump while it stores solar heat, and a car that charges on solar.

    to spare = battery + stored heat + car on solar - grid      (+ consuming, - producing)

A car on a fixed current does count as use, also when manual mode makes solar charging fixed.

A machine started on green may slow the car down, or stop its charging when less than half of its minimum
is left for 5 minutes. The order car, battery, heat stays as it is.

## The answer
- It is about the average of the last 5 minutes, so that a cloud or a kettle doesn't change it at once.
- Change the 1000 W on the Configuration page, under Settings: "Solar power and use count as equal within" (`spareFromWatts`, 100 to 20000).
- Unknown in the first minute after a start, and when the grid meter, the battery or an inverter hasn't answered
  for about 45 seconds. Without a reading of the charger or the heat pump, what they use counts as use.
- A house without solar panels has no color and no line.
- It says nothing about the next hours: the sun may be gone before the machine is done.

`/status-ws` and `/api/live` send it as `spare` in the status. It steers nothing. `enough` in it is only there for version
1.4.0 of the phone app.
