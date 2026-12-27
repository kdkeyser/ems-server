# Monthly peak: short design

**Why:** in Flanders, part of the grid bill follows the highest quarter-hour of import of each month, and every month
counts as at least 2.5 kW. Koen wants to see that peak, and to be told while something can still be done about it.
This first step steers nothing. Slowing the car down or keeping battery for peaks may come later.

**Approaches**
- A. Only show the peak of the month: simple, but it tells people afterwards.
- **B. Also warn, below the drawing, while this quarter-hour is heading for a new peak (Koen's choice).**
- C. Also a notification on the phone: much more work, and can come on top of B.

**Decisions**
- The peak of the month and its time come from the meter (`montly_power_peak_w`, `montly_power_peak_timestamp`).
- Expected for this quarter-hour = what was imported since it began + the import of now for the time that is left.
  The server uses the import total of the meter, so it doesn't matter how the meter counts its running average.
  After a start, the first quarter-hour is unknown.
- A warning needs 1 minute of being above both the peak of this month and a limit (`peakFromWatts`, 2500 W). It ends at once.
- The color behind the drawing stays about starting a machine.
- The peak itself is always visible: on the Devices tab of the phone app, and below the drawing of the web app.
- A meter that doesn't send a peak: nothing is shown.

Built without a separate approval, at Koen's request. How it works: [docs/monthly-peak.md](../../monthly-peak.md).
