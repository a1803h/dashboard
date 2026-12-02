# CamNoProc — LSPosed-модуль для MIUI Camera (Xiaomi 13 Ultra, MIUI 14)

Перехватывает `CaptureRequest.Builder.build()` в `com.android.camera` и отключает:
NR/EDGE (ISP Qualcomm), резкость `org.codeaurora.qcamera3.sharpness.strength`,
MFNR (Xiaomi + Qualcomm), Super Resolution, AI-улучшение (AIIE); опционально — depurple, HDR, LLS.

Установка: APK → LSPosed → включить модуль, область «Камера» → перезапустить Камеру.
Лог: `logcat -s CamNoProc`
