package com.ar.dosarcusina.app.shell;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Another app, for the tests on the phone: an empty screen in a process and a task of its own, which
 * opens what it was given (its data: a file, with its type, or a link) with {@link #EXTRA_APP} as
 * Files, an email app or a notes app does, without asking for a new task, then stays under what opens.
 *
 * <p>Written in Java: it runs in the test APK's own process, which has no copy of Kotlin's library
 * (the tests share the app's, in the app's process).
 */
public class AnotherAppActivity extends Activity {
    /** The package of the app the file or link is opened with. */
    public static final String EXTRA_APP = "dosar.test.app";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri opened = getIntent().getData();
        if (savedInstanceState != null || opened == null) return;
        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setPackage(getIntent().getStringExtra(EXTRA_APP));
        view.setDataAndType(opened, getIntent().getType());
        if (ContentResolver.SCHEME_CONTENT.equals(opened.getScheme())) {
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        startActivity(view);
    }
}
