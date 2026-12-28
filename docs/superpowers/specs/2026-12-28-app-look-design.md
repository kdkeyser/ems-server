# A new look for the phone app: short design

**Why:** the app looked like a default Android app: a lilac background with green, icons from different drawings, tiny
text, and red for everything that uses power, also for a battery that charges from the sun.

**Koen chose** the mock-ups of 28 December 2026, structure included.

**Decisions**
- Green brings power and red uses it, on Home and in the list of devices, as before. A color for each device was tried
  there and undone: Koen missed at a glance what produces and what uses. The device colors, close to those of the web
  app's charts, are for the day charts only. The house is neutral.
- The icons of the drawing show the state instead of words (Koen's idea): lines and a percentage for the battery, a fan
  that turns while the heat pump uses power, a bolt while it is asked to store heat, a charger, a car or a car with a
  beating bolt, and an arrow along with the power of the grid. Screen readers still get the words.
- The background of the drawing says whether it is a good moment to start a machine.
- One set of line icons, drawn for this app (`EmsIcons.kt`), and a new app icon.
- Manrope as font (SIL Open Font License, in `android/licenses/`).
- Home: the drawing keeps its places and its colored background. The line about spare power is above it, dots move the
  way the power goes, and the totals of today are below it. They come from the same questions as the day charts, so the
  server doesn't change. The app asks one question at a time, because a new one replaces the one before it.
- Car instead of Charger; a History tab with the day charts; Devices, the mode and the settings together in System,
  behind the button at the top.

**In two steps**, each tested by Koen: 1. colors, icons, font and Home. 2. Car, History and System. On request, History also shows a week, month or year, as bars; the hint above its chart is gone.
