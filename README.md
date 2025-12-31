# MSRIT_24OD20_ON_Device_AI_ML_A_recommender_for_Android_apps_based_on_app_usage_sequence_data

SRIB-PRISM Program

An Android application that tracks the usage of apps even in the background and provides notifications. This app can monitor app usage ,filter out system apps 
and store data about the usage duration.

**Clone the repository**:
```bash
   git clone https://github.ecodesamsung.com/SRIB-PRISM/MSRIT_24OD20_ON_Device_AI_ML_A_recommender_for_Android_apps_based_on_app_usage_sequence_data
   cd MSRIT_24OD20_ON_Device_AI_ML_A_recommender_for_Android_apps_based_on_app_usage_sequence_data
```

**Build the APK (using Android Studio)**:
In Android Studio, Go to `Build` -> `Generate App Bundles or APKs` -> `Generate APKs`.
Go to the file path `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk` to get the APK.
Export this file to any mobile device and install and run it.

**Project files**:
- APK: `apk` directory has `app-debug-androidTest.apk`.
- PPT: `ppt` directory has all the monthly review PPTs.
- Architecture: `arch` directory has the `architecture_and_training.png`
- Demo video: `demo` directory has the demo video.

**Code Usage**:
- `app/src/main/java/com/example/appusage/` directory contains all the kotlin source code files.
- `app/notebooks` directory contains all the Jupyter Notebooks that were used to train the models.
- `app/src/main/assets` directory contains all the compiled model files. `bpr_ondevice.tflite` and `mlp_ondevice.tflite` are the ones being used.

**Note**:
- compileSdk = 35
- minSdk = 24
- targetSdk = 34
