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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.thunderdog.challegram.telegram.ConnectionLog;
import org.thunderdog.challegram.tool.Screen;
import org.thunderdog.challegram.tool.UI;

/**
 * On-screen log of what the app is doing with our Firebase servers, so it is
 * possible to see what happens without logcat. Tap the "log" chip to fold it.
 */
public final class LogOverlay {
  private static final Handler HANDLER = new Handler(Looper.getMainLooper());

  private LogOverlay () { }

  public static void install (Activity activity) {
    try {
      ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();

      FrameLayout overlay = new FrameLayout(activity);
      overlay.setLayoutParams(new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

      TextView chip = new TextView(activity);
      chip.setText("\u043b\u043e\u0433 \u25b8");
      chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
      chip.setTextColor(0xFFFFFFFF);
      chip.setGravity(Gravity.CENTER);
      chip.setPadding(Screen.dp(8f), Screen.dp(4f), Screen.dp(8f), Screen.dp(4f));
      GradientDrawable chipBackground = new GradientDrawable();
      chipBackground.setColor(0xCC2B5278);
      chipBackground.setCornerRadius(Screen.dp(6f));
      chip.setBackground(chipBackground);
      int statusBarHeight = 0;
      int statusBarId = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
      if (statusBarId > 0) {
        statusBarHeight = activity.getResources().getDimensionPixelSize(statusBarId);
      }
      FrameLayout.LayoutParams chipParams = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        Gravity.TOP | Gravity.START);
      chipParams.topMargin = statusBarHeight + Screen.dp(6f);
      chipParams.leftMargin = Screen.dp(6f);
      chip.setLayoutParams(chipParams);
      overlay.addView(chip);

      LinearLayout panel = new LinearLayout(activity);
      panel.setOrientation(LinearLayout.VERTICAL);
      panel.setPadding(Screen.dp(8f), Screen.dp(6f), Screen.dp(8f), Screen.dp(8f));
      GradientDrawable panelBackground = new GradientDrawable();
      panelBackground.setColor(0xF20E1621);
      panelBackground.setCornerRadius(Screen.dp(8f));
      panel.setBackground(panelBackground);
      FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, Screen.dp(190f), Gravity.BOTTOM);
      panelParams.leftMargin = Screen.dp(4f);
      panelParams.rightMargin = Screen.dp(4f);
      panelParams.bottomMargin = Screen.dp(4f);
      panel.setLayoutParams(panelParams);

      TextView title = new TextView(activity);
      title.setText("\u0447\u0442\u043e \u043f\u0440\u043e\u0438\u0441\u0445\u043e\u0434\u0438\u0442 \u0441 \u0441\u0435\u0440\u0432\u0435\u0440\u0430\u043c\u0438 Firebase");
      title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
      title.setTextColor(0xFF8A9BA8);
      title.setPadding(0, 0, 0, Screen.dp(3f));
      panel.addView(title);

      TextView text = new TextView(activity);
      text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
      text.setTextColor(0xFFA8C7E8);
      text.setTypeface(Typeface.MONOSPACE);
      ScrollView scroll = new ScrollView(activity);
      scroll.addView(text);
      panel.addView(scroll, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

      Runnable[] refresh = new Runnable[1];
      refresh[0] = () -> {
        text.setText(ConnectionLog.getText());
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
      };

      ConnectionLog.Listener listener = () -> {
        HANDLER.removeCallbacks(refresh[0]);
        HANDLER.postDelayed(refresh[0], 150);
      };
      ConnectionLog.addListener(listener);

      chip.setOnClickListener(v -> {
        boolean visible = scroll.getVisibility() == View.VISIBLE;
        scroll.setVisibility(visible ? View.GONE : View.VISIBLE);
        chip.setText(visible ? "\u043b\u043e\u0433 \u25b8" : "\u043b\u043e\u0433 \u25be");
        if (!visible) {
          refresh[0].run();
        }
      });

      panel.setOnLongClickListener(v -> {
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("Firebase log", ConnectionLog.getText()));
        UI.showToast("\u041b\u043e\u0433 \u0441\u043a\u043e\u043f\u0438\u0440\u043e\u0432\u0430\u043d", android.widget.Toast.LENGTH_SHORT);
        return true;
      });

      overlay.addView(panel);
      root.addView(overlay);
      refresh[0].run();
    } catch (Throwable ignored) {
      // the log must never prevent the app from working
    }
  }
}
