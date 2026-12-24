# Build from an Android phone

1. Open Build > Pipelines in this GitLab project.
2. Wait for the `debug_apk` job to finish.
3. If successful, open the job and download `app-debug.apk` from Job artifacts.
4. Open the APK on the phone and follow Android's install prompts.

The first pipeline verifies whether the runner image includes Android SDK Platform 35 and JDK 17. If it fails, inspect the job log and adjust the CI image/setup. No APK is ready until the pipeline succeeds.
