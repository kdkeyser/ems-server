# The day of one item: short design

**Why:** the Overview of the phone app shows what each item (solar, grid, battery, house, charger, heat pump) does now.
Koen also wants to see it over a day.

**Approaches**
- **A. A tap on an item opens a screen with its day (Koen's choice).** The drawing stays clean, and each chart gets the full width.
- B. One chart with all items below the drawing: nothing to tap, but six lines are hard to read on a phone.
- C. A History tab where people choose the item: easier to find, but more taps and a fourth tab.

**Decisions**
- Only the phone app. The web app has its History page.
- On the screen: the total, the power through the day, and arrows to other days. Touching the chart tells the power at
  that moment. Grid and battery have two totals, and a chart that goes above and below zero.
- Green and red mean the same as in the drawing. Above or below zero, and the words, say it too.
- A tap no longer leads to the Charger or Devices tab; those stay in the bar at the bottom. The house can be tapped too.
- The app asks over `/ws`, where it is signed in: only `/ws` and `/status-ws` can be reached from outside the home, and
  `/status-ws` is open to anyone, while a day tells when people are home.
- The server says at sign-in whether it can answer (`hasHistory`). An older server says nothing, and would end the
  connection when asked: the app then doesn't ask.
- One answer: averages per 5 minutes and the totals of the day, for one item. A new question replaces the one before it.
- The amounts are those of the web app's History page, also "at least" for a house that wasn't known all day.
- Today renews itself every 5 minutes. Days are Belgian days.
- Weeks and months may come later, on the same screen.

Built without a separate approval of this text, as Koen asked for the feature before it.
