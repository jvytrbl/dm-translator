# kotlinx.serialization and OkHttp ship their own consumer R8 rules.
# Strip android.util.Log calls from release builds as a second line of defence.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
}
