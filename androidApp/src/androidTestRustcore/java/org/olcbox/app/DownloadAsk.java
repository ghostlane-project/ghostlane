package org.olcbox.app;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;

/**
 * The test APK as an app of its own, under its own uid: it asks Android's
 * DownloadManager for a file ({@code url}), or says how far one is ({@code id}),
 * and answers in the broadcast's result, which {@code am broadcast} prints.
 *
 * Java, because the test APK's own process has no Kotlin library: that is in the
 * app's APK.
 */
public final class DownloadAsk extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        DownloadManager manager = context.getSystemService(DownloadManager.class);
        String url = intent.getStringExtra("url");
        if (url != null) {
            long id = manager.enqueue(new DownloadManager.Request(Uri.parse(url)));
            setResultData("id=" + id);
            return;
        }
        long id = Long.parseLong(intent.getStringExtra("id"));
        if (intent.hasExtra("remove")) {
            setResultData("removed=" + manager.remove(id));
            return;
        }
        try (Cursor row = manager.query(new DownloadManager.Query().setFilterById(id))) {
            setResultData(row.moveToFirst()
                ? "status=" + row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    + " reason=" + row.getInt(row.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                : "status=none");
        }
    }
}
