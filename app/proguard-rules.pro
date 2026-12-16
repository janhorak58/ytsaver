# youtubedl-android 0.18.1 unzips its Python/FFmpeg payloads with commons-compress 1.12;
# ExtraFieldUtils.<clinit> creates every ZipExtraField through Class.newInstance().
# Without this rule the first download crashes with ExceptionInInitializerError.
-keepclassmembers class * implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
}

# Only needed if YoutubeDL.getInfo() is ever called (Jackson binds mapper.VideoInfo by reflection).
-keep class com.yausername.youtubedl_android.mapper.** { *; }

# Readable stack traces; decode them with dist/ytsaver-mapping.txt (retrace).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
