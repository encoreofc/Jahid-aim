# Carrom Aid (Kotlin, Jetpack Compose + overlay)

Build: push to GitHub, run the "build-apk" workflow, download artifact `carrom-aid-debug-apk` (app-debug.apk).
Local: `gradle testDebugUnitTest assembleDebug` (Gradle 8.7, JDK 17, Android SDK 34).
Needs root (screencap and input are run via `su`). Geometry is for a 720x1604 screen only (see Geo.kt).

## Lab (data collection for unknown values)
Lab files go to /sdcard/Android/data/com.guy.carromaid/files/lab (read as root: `su -c "cat <path>/summary.csv"`).
- Dump: frame jpg + per-circle detection log (hsv, votes, status) + threshold sweep + detected vs configured pockets.
- Slide: moves the striker along the bar to x=300, dumps before/after.
- Pull: drags the striker straight down by "lab pull px" (switch flips to up), logs striker trace until still.
- Rec: once per second logs striker position, on-baseline flag, coin counts, board-changed flag.
