# External Spider DEX files link against these host classes by their original names.
-keep class com.github.catvod.** { *; }

# Gson reads these persisted models by field name, including caches from older builds.
-keep class dev.prologue.TmdbWork { *; }
-keep class dev.prologue.TmdbId { *; }
-keep class dev.prologue.TmdbImage { *; }
-keep class dev.prologue.TmdbImageSize { *; }
-keep class dev.prologue.model.Film { *; }
-keep class dev.prologue.TmdbArtwork$Hero* { *; }
-keepattributes Signature

# Spider code can invoke these parent class loader libraries directly.
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class com.google.gson.** { *; }

# Media3 discovers the FFmpeg renderer by name. JNI also resolves decoder classes.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
