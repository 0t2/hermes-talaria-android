package me.zerot2.talaria;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;

/** Runs in the test APK, outside the app. Only synthetic content can be shared. */
public class ShareFixture extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ArrayList<Uri> items = new ArrayList<>();
        String[] suffix = {".jpg", ".mp4", ".txt"};
        String prefix = "qa-share-" + System.nanoTime() + "-";
        for (int n = 0; n < 12; n++) {
            items.add(Uri.parse("content://me.zerot2.talaria.debug.test.share/" + prefix + n + suffix[n % 3]));
        }
        Intent share = new Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .setClassName("me.zerot2.talaria.debug", "me.zerot2.talaria.integration.ShareActivity")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, items)
            .putExtra(Intent.EXTRA_TEXT, "Mixed share fixture")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData clip = ClipData.newRawUri(null, items.get(0));
        for (int i = 1; i < items.size(); i++) clip.addItem(new ClipData.Item(items.get(i)));
        share.setClipData(clip);
        startActivity(share);
        finish();
    }

    public static class Files extends ContentProvider {
        @Override public boolean onCreate() { return true; }
        @Override public String getType(Uri uri) {
            String name = uri.getLastPathSegment();
            return name.endsWith(".mp4") ? "video/mp4" : name.endsWith(".jpg") ? "image/jpeg" : "text/plain";
        }
        @Override public Cursor query(Uri uri, String[] fields, String where, String[] args, String sort) {
            MatrixCursor rows = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            rows.addRow(new Object[]{uri.getLastPathSegment(), 3L});
            return rows;
        }
        @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
            if (!"r".equals(mode)) throw new FileNotFoundException();
            File sample = new File(getContext().getCacheDir(), "sample");
            try (FileOutputStream out = new FileOutputStream(sample)) {
                out.write(new byte[]{1,2,3});
            } catch (IOException e) {
                throw new FileNotFoundException();
            }
            return ParcelFileDescriptor.open(sample, ParcelFileDescriptor.MODE_READ_ONLY);
        }
        @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
        @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
        @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
    }
}
