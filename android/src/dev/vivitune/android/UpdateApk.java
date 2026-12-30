package dev.vivitune.android;

import android.content.*;
import android.content.pm.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import io.nekohasekai.engine.Engine;
import java.io.*;
import java.util.Arrays;

// A single verified, app-private APK, granted read-only to the system installer.
public final class UpdateApk extends ContentProvider {
    private static final Uri URI = Uri.parse("content://dev.vivitune.android.updates/ViviTune.apk");
    private static final String MIME = "application/vnd.android.package-archive";

    private static File file(Context context) { return new File(context.getCacheDir(), "ViviTune.apk"); }

    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    static boolean matches(PackageInfo installed, PackageInfo next, String expected) {
        Signature[] current = signers(installed);
        return next != null && installed.packageName.equals(next.packageName)
                && expected.equals(next.versionName) && next.versionCode > installed.versionCode
                && current != null && current.length > 0 && Arrays.equals(current, signers(next));
    }

    static Intent download(Context context, String expected) throws Exception {
        PackageManager pm = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
        File temp = File.createTempFile("update-", ".apk", context.getCacheDir());
        try {
            Engine.downloadUpdate(installed.versionName, expected, temp.getPath());
            PackageInfo next = pm.getPackageArchiveInfo(temp.getPath(), flags);
            if (!matches(installed, next, expected)) {
                throw new IOException("Версия или подпись APK не совпадает");
            }
            if (!temp.renameTo(file(context))) throw new IOException("Не удалось сохранить обновление");
        } finally {
            temp.delete();
        }
        return new Intent(Intent.ACTION_VIEW).setDataAndType(URI, MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return URI.equals(uri) ? MIME : null; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!URI.equals(uri) || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        if (!URI.equals(uri)) return null;
        if (projection == null) projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(projection);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : projection) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add("ViviTune.apk");
            else if (OpenableColumns.SIZE.equals(column)) row.add(file(getContext()).length());
            else row.add(null);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
}
