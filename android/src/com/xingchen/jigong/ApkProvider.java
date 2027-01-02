package com.xingchen.jigong;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/** Serves files from cacheDir to other apps with a read grant:
 *  content://.../<name>.apk      -> cacheDir/updates (update installer)
 *  content://.../pdf/<name>.pdf  -> cacheDir/pdf (PDF 工资表分享)
 *  content://.../excel/<name>.xlsx -> cacheDir/excel (Excel 记工表分享) */
public class ApkProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    private File resolve(Uri uri) throws FileNotFoundException {
        List<String> seg = uri.getPathSegments();
        String dirName = "updates";
        String name;
        if (seg.size() == 2 && "pdf".equals(seg.get(0))) {
            dirName = "pdf";
            name = seg.get(1);
        } else if (seg.size() == 2 && "excel".equals(seg.get(0))) {
            dirName = "excel";
            name = seg.get(1);
        } else if (seg.size() == 1) {
            name = seg.get(0);
        } else {
            throw new FileNotFoundException("bad path");
        }
        if (name == null || name.contains("/") || name.contains("..")) {
            throw new FileNotFoundException("bad name");
        }
        File f = new File(new File(getContext().getCacheDir(), dirName), name);
        if (!f.exists()) throw new FileNotFoundException(name);
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        List<String> seg = uri.getPathSegments();
        if (seg.size() == 2 && "pdf".equals(seg.get(0))) return "application/pdf";
        if (seg.size() == 2 && "excel".equals(seg.get(0)))
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        return "application/vnd.android.package-archive";
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
