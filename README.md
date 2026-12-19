# OfferCheck

An Android overlay that reads a delivery offer off the screen with on-device OCR and shows a one-glance verdict: GREAT, TAKE IT, BORDERLINE or SKIP. It compares the offer against your own targets for dollars per hour and dollars per mile.

Everything runs on the phone. The app has no INTERNET permission (check `AndroidManifest.xml`), so nothing it reads can leave the device.

## How it works

1. A foreground service captures the screen of the one app you pick (MediaProjection) and draws a small floating card over it.
2. ML Kit text recognition reads pay, miles, minutes and stops from the offer card.
3. OCR is noisy, so each offer is read three times: the full frame, the bottom 60% enlarged 1.5x, and the bottom 60% from a fresh frame. If two reads agree, that value wins. Otherwise the last read is shown with a "check pay" warning.
4. The parser repairs common misreads: a dropped decimal in pay ($710 for $7.10), miles read as 74 for 7.4, and pay with one or two digits and no decimal point is rejected.
5. The verdict uses the worst of three ratios: dollars per hour over target, dollars per mile over target, and an optional maximum distance. GREAT is 1.30 or more, TAKE IT is 0.95 or more, BORDERLINE is 0.80 or more, SKIP is below that.

Defaults are $22 per hour and $1.20 per mile. Both are editable in the app.

## Evaluation

I checked the reader against 50 screenshots contributed by volunteer drivers, plus one extra failure case found separately. I labeled the true values by hand with AI assistance, and the labels are in `eval/labels.csv`. The screenshots are not published because they show addresses and map positions.

The labeled set is split 70/30 with a fixed seed (42). The extra failure case sits in the tuning split only. `python3 eval/evaluate.py` reprints every number below and checks that each displayed rate and verdict follows from the values the app read.

| | Result |
|---|---|
| Screenshots where an offer card was shown | 47 of 50 |
| Pay, miles and minutes read correctly | 47 of 47 |
| Stops read correctly | 46 of 47 |
| All four fields correct | 46 of 47 |
| Held out test split (15 screenshots, 14 with a card) | 14 of 14 on all four fields |
| Verdict matches the verdict computed from true values | 47 of 47 |

The sample is small (n=47), so read these as a sanity check, not a benchmark.

## Where it fails

- 3 screenshots showed no offer card, so nothing was rated.
- One offer had its stops read as 1 instead of 3. The verdict was unaffected.
- The add-on note (a "+$" bonus) was missing on 2 of 3 add-on offers. I don't know why yet.
- One offer showed a false add-on note. The check scans the whole screen, so a "+$2.50" surge pill most likely triggered it.
- Miles were read as 72 instead of 7.2 once. The parser caught it and the card said "Miles read as 72, using 7.2".
- A separate case read pay as $1.00 instead of $14.85. Two of the three reads agreed on the wrong value, so no warning appeared. It is in the tuning split and not counted in the test numbers.

## Limits

- Android only (8.0 and up).
- Capture stops when the screen turns off, and you have to restart it.
- No per read OCR logs are kept, so I can't measure how much the three read vote helps compared with a single read.

## Build

Needs JDK 17 and Gradle 8.7.

    gradle assembleDebug

Pushing to GitHub also builds the APK through Actions. Download it from the run page as the `offercheck-apk` artifact.

Optional: add the repository secrets `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` to sign every build with the same key, so new APKs install as updates over old ones. Without them the default debug key is used.

## Disclaimer

An independent project, not affiliated with or endorsed by any delivery company. It only reads your own screen. It does not log in, send data or tap anything for you. Check the terms of the platform you use it with, and don't use it while driving.

## License

MIT, see `LICENSE`.
