# External Spider DEX files link against these host classes by their original names.
-keep class com.github.catvod.** { *; }

# Gson reads these persisted models by field name, including caches from older builds.
-keep class dev.prologue.v2.TmdbWork { *; }
-keep class dev.prologue.v2.TmdbId { *; }
-keep class dev.prologue.v2.TmdbImage { *; }
-keep class dev.prologue.v2.TmdbImageSize { *; }
-keep class dev.prologue.v2.model.Film { *; }
-keep class dev.prologue.v2.TmdbArtwork$Hero* { *; }
-keepattributes Signature

# Spider code can invoke these parent class loader libraries directly.
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class com.google.gson.** { *; }
