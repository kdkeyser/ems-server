# Monthly peak

In Flanders, part of the grid bill follows the quarter-hour with the highest import of each month (capaciteitstarief).
Every month counts as at least 2.5 kW. See the [regulator's explanation](https://www.vlaamsenutsregulator.be/elektriciteit-en-aardgas/nettarieven/capaciteitstarief).

## What people see
- **The peak of this month**, with its date and time: below the drawing in the web app, and at the grid meter on the
  System screen of the phone app, behind the button at the top right.
- **A warning on the first screen** of both apps, while this quarter-hour is heading for a new peak. It is gone once
  the quarter-hour will stay below it, and when there is no connection to the server.

It steers nothing: the car, the battery and the heat pump don't know about it.

## How it is worked out (`ems/PeakWatch.kt`)
- The peak and its time come from the meter: `montly_power_peak_w` (HomeWizard's spelling) and
  `montly_power_peak_timestamp`. A meter that doesn't send a peak shows nothing.
- What the quarter-hour is heading for is what was imported since it began, by the meter's import total, plus the
  import of now for the rest of it. 5 minutes of 1 kW and then 10 of 7 kW make 5 kW. Export doesn't make up for import.
- There is a warning after 1 minute above both the peak of this month and the limit. The limit is on the
  Configuration page, under Settings: "Warn about a new monthly peak above" (`peakFromWatts`, 1000 to 20000, default 2500).
- After a start of the server, or a change of the configuration, there are no warnings until the next quarter-hour begins.

`/status-ws` and `/api/live` send it as `peak` in the status: `monthW`, `monthAt` in milliseconds, and `expectedW`
only while there is a warning.
