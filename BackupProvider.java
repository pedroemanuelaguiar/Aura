package com.pedro.farmandoaura;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Guarda o último backup gerado e entrega o arquivo (só leitura) ao app escolhido em "Enviar backup". */
public class BackupProvider extends ContentProvider {
    static final String AUTHORITY = "com.pedro.farmandoaura.backup";

    private static File file(Context c) { return new File(c.getFilesDir(), "ultimo-backup.json"); }

    static void store(Context c, byte[] bytes) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file(c))) { out.write(bytes); }
    }

    static Uri uri(String name) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(name).build();
    }

    /** Copia o backup para o lugar que a pessoa escolheu. */
    static void copyTo(Context c, Uri dest) throws IOException {
        try (InputStream in = new FileInputStream(file(c));
             OutputStream out = c.getContentResolver().openOutputStream(dest)) {
            if (out == null) throw new IOException("sem acesso ao arquivo");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    @Override
    public boolean onCreate() { return true; }

    @Override
    public String getType(Uri uri) { return "application/json"; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("somente leitura");
        return ParcelFileDescriptor.open(file(getContext()), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = uri.getLastPathSegment();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = file(getContext()).length();
        }
        MatrixCursor c = new MatrixCursor(cols, 1);
        c.addRow(row);
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }

    @Override
    public int update(Uri uri, ContentValues values, String sel, String[] args) { throw new UnsupportedOperationException(); }

    @Override
    public int delete(Uri uri, String sel, String[] args) { throw new UnsupportedOperationException(); }
}
