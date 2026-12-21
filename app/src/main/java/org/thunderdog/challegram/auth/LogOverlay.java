/*
 * This file is a part of Telegram X
 * Copyright © 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.thunderdog.challegram.auth;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.thunderdog.challegram.telegram.ConnectionLog;
import org.thunderdog.challegram.tool.Screen;

/**
 * Small chip that shows the state of our own servers and opens the log in a
 * dialog, so it never covers buttons or the keyboard.
 */
public final class LogOverlay {
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());

  private LogOverlay () { }

  public static void install (final Activity activity) {
    try {
      ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();

      final TextView chip = new TextView(activity);
      chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f);
      chip.setTextColor(0xFFFFFFFF);
      chip.setGravity(Gravity.CENTER);
      chip.setPadding(Screen.dp(7f), Screen.dp(3f), Screen.dp(7f), Screen.dp(3f));
      GradientDrawable background = new GradientDrawable();
      background.setColor(0x992B5278);
      background.setCornerRadius(Screen.dp(6f));
      chip.setBackground(background);

      int statusBarHeight = 0;
      int statusBarId = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
      if (statusBarId > 0) {
        statusBarHeight = activity.getResources().getDimensionPixelSize(statusBarId);
      }
      FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.TOP | Gravity.START);
      params.topMargin = statusBarHeight + Screen.dp(4f);
      params.leftMargin = Screen.dp(4f);
      chip.setLayoutParams(params);

      final Runnable update = new Runnable() {
        @Override
        public void run () {
          chip.setText(AuthManager.databaseStateLabel());
          HANDLER.postDelayed(this, 1000);
        }
      };

      chip.setOnClickListener(v -> showLog(activity));
      chip.setOnLongClickListener(v -> {
        HANDLER.removeCallbacks(update);
        ((ViewGroup) chip.getParent()).removeView(chip);
        Toast.makeText(activity, "\u0427\u0438\u043f \u0441\u043a\u0440\u044b\u0442", Toast.LENGTH_SHORT).show();
        return true;
      });

      root.addView(chip);
      HANDLER.post(update);
    } catch (Throwable ignored) {
      // the log must never prevent the app from working
    }
  }

  private static void showLog (final Activity activity) {
    try {
      final TextView text = new TextView(activity);
      text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
      text.setTypeface(Typeface.MONOSPACE);
      text.setTextColor(0xFFA8C7E8);
      text.setText(ConnectionLog.getText());
      text.setPadding(Screen.dp(12f), Screen.dp(8f), Screen.dp(12f), Screen.dp(8f));

      ScrollView scroll = new ScrollView(activity);
      scroll.addView(text);

      new AlertDialog.Builder(activity)
        .setTitle(AuthManager.databaseStateLabel())
        .setView(scroll)
        .setPositiveButton("\u041a\u043e\u043f\u0438\u0440\u043e\u0432\u0430\u0442\u044c", (dialog, which) -> {
          ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
          clipboard.setPrimaryClip(ClipData.newPlainText("log", ConnectionLog.getText()));
          Toast.makeText(activity, "\u041b\u043e\u0433 \u0441\u043a\u043e\u043f\u0438\u0440\u043e\u0432\u0430\u043d", Toast.LENGTH_SHORT).show();
        })
        .setNegativeButton("\u0417\u0430\u043a\u0440\u044b\u0442\u044c", null)
        .show();
    } catch (Throwable ignored) {
      // ignore
    }
  }
}
