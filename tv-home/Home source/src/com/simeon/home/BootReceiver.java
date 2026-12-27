package com.simeon.home;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Backup for a cold boot in case the guard service has been switched off. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        HomeGuard.showHome(context.getApplicationContext());
    }
}
