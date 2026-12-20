/*
 * This file is a part of Telegram X
 * Copyright \u00a9 2014 (tgx-android@pm.me)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */
package org.thunderdog.challegram.telegram;

import android.os.SystemClock;

import androidx.annotation.AnyThread;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.drinkless.tdlib.TdApi;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Tiny in-memory log of what the Telegram client is actually doing:
 * authorization steps, connection state changes, TDLib errors.
 *
 * <p>It is displayed on screen (see {@code MainActivity}) so it is possible to
 * see why connecting takes long, without a logcat.</p>
 */
public final class ConnectionLog {
  public interface Listener {
    void onConnectionLogChanged ();
  }

  private static final int MAX_LINES = 220;

  private static final ArrayDeque<String> lines = new ArrayDeque<>();
  private static final List<Listener> listeners = new ArrayList<>();
  private static final long startTime = SystemClock.elapsedRealtime();

  private ConnectionLog () { }

  @AnyThread
  public static void add (@NonNull String line) {
    long elapsedMs = SystemClock.elapsedRealtime() - startTime;
    String stamped = String.format(Locale.US, "%6.1fs  %s", elapsedMs / 1000.0, line);
    List<Listener> copy;
    synchronized (lines) {
      lines.addLast(stamped);
      while (lines.size() > MAX_LINES) {
        lines.removeFirst();
      }
      copy = new ArrayList<>(listeners);
    }
    for (Listener listener : copy) {
      listener.onConnectionLogChanged();
    }
  }

  @AnyThread
  public static void add (@NonNull String format, @Nullable Object... args) {
    String line;
    try {
      line = String.format(Locale.US, format, args);
    } catch (Throwable t) {
      // A broken format string must never bring the client down
      line = format;
    }
    add(line);
  }

  @AnyThread
  public static void addListener (@NonNull Listener listener) {
    synchronized (lines) {
      listeners.add(listener);
    }
  }

  @AnyThread
  public static void removeListener (@NonNull Listener listener) {
    synchronized (lines) {
      listeners.remove(listener);
    }
  }

  @AnyThread
  public static void clear () {
    synchronized (lines) {
      lines.clear();
    }
  }

  @NonNull
  @AnyThread
  public static String getText () {
    synchronized (lines) {
      StringBuilder b = new StringBuilder();
      for (String line : lines) {
        b.append(line).append('\n');
      }
      return b.toString();
    }
  }

  @NonNull
  public static String authorizationStatusName (int status) {
    switch (status) {
      case Tdlib.Status.UNAUTHORIZED:
        return "\u043d\u0435 \u0430\u0432\u0442\u043e\u0440\u0438\u0437\u043e\u0432\u0430\u043d";
      case Tdlib.Status.READY:
        return "\u0433\u043e\u0442\u043e\u0432";
      case Tdlib.Status.UNKNOWN:
      default:
        return "\u043d\u0435\u0438\u0437\u0432\u0435\u0441\u0442\u043d\u043e";
    }
  }

  @NonNull
  public static String connectionStateName (int state) {
    switch (state) {
      case ConnectionState.CONNECTED:
        return "\u043f\u043e\u0434\u043a\u043b\u044e\u0447\u0435\u043d\u043e";
      case ConnectionState.UPDATING:
        return "\u043f\u043e\u0434\u043a\u043b\u044e\u0447\u0435\u043d\u043e (\u043e\u0431\u043d\u043e\u0432\u043b\u0435\u043d\u0438\u0435)";
      case ConnectionState.CONNECTING:
        return "\u0441\u043e\u0435\u0434\u0438\u043d\u044f\u0435\u0442\u0441\u044f\u2026";
      case ConnectionState.CONNECTING_TO_PROXY:
        return "\u0441\u043e\u0435\u0434\u0438\u043d\u044f\u0435\u0442\u0441\u044f \u0447\u0435\u0440\u0435\u0437 \u043f\u0440\u043e\u043a\u0441\u0438\u2026";
      case ConnectionState.WAITING_FOR_NETWORK:
        return "\u043d\u0435\u0442 \u0441\u0435\u0442\u0438";
      case ConnectionState.UNKNOWN:
      default:
        return "\u043d\u0435\u0438\u0437\u0432\u0435\u0441\u0442\u043d\u043e";
    }
  }

  @NonNull
  public static String authorizationStateName (@NonNull TdApi.AuthorizationState state) {
    switch (state.getConstructor()) {
      case TdApi.AuthorizationStateWaitTdlibParameters.CONSTRUCTOR:
        return "\u0438\u043d\u0438\u0446\u0438\u0430\u043b\u0438\u0437\u0430\u0446\u0438\u044f TDLib";
      case TdApi.AuthorizationStateWaitPhoneNumber.CONSTRUCTOR:
        return "\u043e\u0436\u0438\u0434\u0430\u043d\u0438\u0435 \u043d\u043e\u043c\u0435\u0440\u0430 \u0442\u0435\u043b\u0435\u0444\u043e\u043d\u0430";
      case TdApi.AuthorizationStateWaitPremiumPurchase.CONSTRUCTOR:
        return "\u043e\u0436\u0438\u0434\u0430\u043d\u0438\u0435 Telegram Premium";
      case TdApi.AuthorizationStateWaitEmailAddress.CONSTRUCTOR:
        return "\u043e\u0436\u0438\u0434\u0430\u043d\u0438\u0435 e-mail";
      case TdApi.AuthorizationStateWaitEmailCode.CONSTRUCTOR:
        return "\u043e\u0436\u0438\u0434\u0430\u043d\u0438\u0435 \u043a\u043e\u0434\u0430 \u0438\u0437 \u043f\u0438\u0441\u044c\u043c\u0430";
      case TdApi.AuthorizationStateWaitCode.CONSTRUCTOR:
        return "\u043e\u0436\u0438\u0434\u0430\u043d\u0438\u0435 \u043a\u043e\u0434\u0430 \u0438\u0437 SMS/Telegram";
      case TdApi.AuthorizationStateWaitOtherDeviceConfirmation.CONSTRUCTOR:
        return "\u043f\u043e\u0434\u0442\u0432\u0435\u0440\u0436\u0434\u0435\u043d\u0438\u0435 \u043d\u0430 \u0434\u0440\u0443\u0433\u043e\u043c \u0443\u0441\u0442\u0440\u043e\u0439\u0441\u0442\u0432\u0435";
      case TdApi.AuthorizationStateWaitRegistration.CONSTRUCTOR:
        return "\u0440\u0435\u0433\u0438\u0441\u0442\u0440\u0430\u0446\u0438\u044f";
      case TdApi.AuthorizationStateWaitPassword.CONSTRUCTOR:
        return "\u043e\u0436\u0438\u0434\u0430\u043d\u0438\u0435 \u043f\u0430\u0440\u043e\u043b\u044f";
      case TdApi.AuthorizationStateReady.CONSTRUCTOR:
        return "\u0432\u0445\u043e\u0434 \u0432\u044b\u043f\u043e\u043b\u043d\u0435\u043d";
      case TdApi.AuthorizationStateLoggingOut.CONSTRUCTOR:
        return "\u0432\u044b\u0445\u043e\u0434";
      case TdApi.AuthorizationStateClosing.CONSTRUCTOR:
        return "\u0437\u0430\u043a\u0440\u044b\u0442\u0438\u0435";
      case TdApi.AuthorizationStateClosed.CONSTRUCTOR:
        return "\u0437\u0430\u043a\u0440\u044b\u0442\u043e";
      default:
        return state.getClass().getSimpleName();
    }
  }

  @NonNull
  public static String errorName (@NonNull TdApi.Error error) {
    String message = error.message != null ? error.message : "";
    if (message.startsWith("Call to method")) {
      // Shorten the extremely long "Call to method X have unexpected result Y"
      int index = message.indexOf("have unexpected result");
      if (index != -1) {
        message = message.substring(index);
      }
    }
    return error.code + " " + message;
  }
}
