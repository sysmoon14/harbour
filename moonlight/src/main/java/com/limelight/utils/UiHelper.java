package com.limelight.utils;

import android.content.Context;
import android.os.Build;
import android.view.Display;
import android.view.WindowManager;

/** Changed for Harbour, December 2026: all that's left of Moonlight's is what the decoder and the controllers ask. */
public class UiHelper {
    public static Display getDisplay(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return context.getDisplay();
        } else {
            return ((WindowManager) context.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay();
        }
    }
}
