package com.kaupa.fehcompanion;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String act = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(act) || Intent.ACTION_POWER_CONNECTED.equals(act)) {
            CarHubService.sendAction(context, CarHubService.ACTION_START);
        }
    }
}
