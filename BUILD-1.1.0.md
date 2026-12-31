# PROLOGUE 1.1.0 / Build 28

The two production APKs were built with JDK 17 and Android SDK 34 using:

```sh
./gradlew :app:assembleRelease \
  -PprologueTmdbServiceUrl=https://prologue-tv-qa-7ac61.pages.dev/3 \
  -PprologueOperationsUrl=https://prologue-tv-download.pages.dev/v1/operations \
  -PprologueOperationsFallbackUrl=https://prologue-analytics-production.zanekang798.workers.dev/v1/operations \
  -PprologueOperationsMirrorUrl=https://gitee.com/zanekkz/prologue-operations-assets/raw/master/production/manifest.json
```

Signing requires the maintainer's own distribution key. No key or credentials are included.
See NOTICE.md for FFmpeg license and corresponding native source.
