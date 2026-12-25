# Worklog — Hours & Mileage tracker

A small personal app for tracking daily work hours per project and car trips
(from → to, kilometres) so fuel reimbursement is easy to claim.

It is a single-file progressive web app (PWA): no server, no account, no build
step. All data is stored in the browser's local storage **on the device only**.

## Features

- **Service days (Hours)** — log a day on a vessel/job: date, vessel, service
  ref, invoice number, PAID/UNPAID, daily-rate type (Greece/Abroad/None) and
  Start/End. The app mirrors the *Service Engineers* spreadsheet exactly:
  splits the day into **normal hours** (inside the configurable 09:30–17:30
  window, covered by the daily rate) and **overtime**, prices overtime by
  weekday / Saturday / Sunday-or-holiday, adds the daily rate and a €50
  once-per-ref project fee, and shows the day's invoice total live. Rates and
  the Greek public-holiday list are editable in the Data tab.
- **Excel export** — one tap produces a real `.xlsx` with the same four sheets
  as your spreadsheet (Service Engineer Details, Data Entry, Summary, Summary
  Pivot), generated entirely offline.
- **Trips** — log date, from, to, km, optional round-trip flag, optional project
  and note. Three ways to get the distance: previously logged routes autofill;
  **Find distance** looks up the driving route on OpenStreetMap
  (Nominatim + OSRM, free, no API key — needs internet); or **Record GPS trip**
  measures the kilometres while you drive.
- **Charged / pending** — every trip carries a reimbursement status. Tap the
  chip on a trip to flip it, or mark a whole period as charged from the
  Report tab, which shows pending vs already-charged € separately.
- **Voice input** — mic buttons on the text fields type what you say.
  Language is selectable in the Data tab (Ελληνικά by default, or English).
- **Report** — pick a period (this/last week, this/last month, all time, custom
  range) and see total hours, km, reimbursement in €, days active, hours and km
  per project, and your most frequent routes.
- **Data** — set the €/km reimbursement rate, export hours/trips as CSV (for
  Excel or invoicing), download/restore a JSON backup, and wipe the device.

## Using it on an Android phone

1. Host this folder anywhere static (GitHub Pages, Netlify, a €0 static host) —
   or simply open the file from any hosted URL you have.
2. Open the URL in Chrome on the phone.
3. Menu (⋮) → **Add to Home screen** → it installs like a regular app,
   opens full-screen, and works offline (service worker caches everything).

Because data is per-device, use **Data → Download backup** to move your log to
a new phone, and restore it there.

## Building a real APK

The `android/` folder contains a minimal wrapper project that packages the
same `index.html` into an installable APK, adding native speech recognition
(Greek included), location permission handling, and saving exports to the
phone's Downloads folder. See [`android/README.md`](android/README.md).

## Files

| File | Purpose |
|---|---|
| `index.html` | The whole app (markup, styles, logic) |
| `manifest.webmanifest` | PWA manifest (name, icons, standalone display) |
| `sw.js` | Service worker — offline cache |
| `icons/` | App icons (192 / 512 px) |
| `android/` | Android Studio project that wraps the app into an APK |
