package com.fj.imgextract;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * 零依赖文件共享 Provider: 把提取结果文件通过 content:// URI 分享出去。
 */
public class SimpleFileProvider extends ContentProvider {

    private static final String TAG = "SimpleFileProvider";
    private File root;

    @Override
    public void attachInfo(Context context, ProviderInfo info) {
        super.attachInfo(context, info);
        root = new File(context.getFilesDir(), "extract");
        if (!root.exists()) root.mkdirs();
    }

    @Override
    public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String path = uri.getEncodedPath();
        if (path == null) throw new FileNotFoundException("no path");
        // content://authority/extract/xxx.bin -> filesDir/extract/xxx.bin
        String rel = path;
        if (rel.startsWith("/extract/")) rel = rel.substring("/extract/".length());
        File f = new File(root, rel);
        try {
            if (!f.getCanonicalPath().startsWith(root.getCanonicalPath())) {
                throw new FileNotFoundException("bad path");
            }
        } catch (java.io.IOException e) {
            throw new FileNotFoundException("path resolve failed: " + e.getMessage());
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return "application/octet-stream"; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}