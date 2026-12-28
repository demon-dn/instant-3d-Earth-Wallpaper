# Keep Android framework entry points for R8 full mode
-keep class com.ecosystem.earthwallpaper.wallpaper.EarthWallpaperService {
    public <init>();
}
-keep class com.ecosystem.earthwallpaper.ui.SettingsActivity {
    public <init>();
}

# Keep GMS Location / Tasks @KeepName constructors under R8 full mode
-keep @com.google.android.gms.common.annotation.KeepName class * {
    public <init>(...);
}

# Android 16 (API 36) WallpaperDescription is absent from framework.jar on API 33-35
-dontwarn android.app.wallpaper.WallpaperDescription
