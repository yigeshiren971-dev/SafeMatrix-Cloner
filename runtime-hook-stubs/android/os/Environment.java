package android.os;

import java.io.File;

/**
 * Compile-time stub exposing AOSP {@code android.os.Environment.UserEnvironment}
 * so {@code LjmUserEnvironment} can subclass it cleanly.
 * Never packaged into the output DEX.
 */
public class Environment {

    public static File getExternalStorageDirectory() {
        return null;
    }

    public static String getExternalStorageState() {
        return "mounted";
    }

    public static class UserEnvironment {
        public UserEnvironment(int userId) {
        }

        public File[] getExternalDirs() {
            return null;
        }

        public File getExternalStorageDirectory() {
            return null;
        }

        public File getExternalStoragePublicDirectory(String type) {
            return null;
        }

        public File[] buildExternalStoragePublicDirs(String type) {
            return null;
        }

        public File[] buildExternalStorageAndroidDataDirs() {
            return null;
        }

        public File[] buildExternalStorageAndroidObbDirs() {
            return null;
        }

        public File[] buildExternalStorageAppDataDirs(String packageName) {
            return null;
        }

        public File[] buildExternalStorageAppMediaDirs(String packageName) {
            return null;
        }

        public File[] buildExternalStorageAppObbDirs(String packageName) {
            return null;
        }

        public File[] buildExternalStorageAppFilesDirs(String packageName) {
            return null;
        }

        public File[] buildExternalStorageAppCacheDirs(String packageName) {
            return null;
        }
    }
}
