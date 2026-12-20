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
package org.thunderdog.challegram.telegram;

import android.os.SystemClock;

import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Checks whether Telegram data centers are reachable from the current network.
 *
 * <p>TDLib stays in "connecting" forever when TCP connections to the data
 * centers are blackholed, which is invisible from inside TDLib. This probe does
 * a plain TCP connect to a couple of well-known data center addresses (and to a
 * control address) and writes the result into {@link ConnectionLog}.</p>
 */
public final class TelegramReachability {
  private static final int TIMEOUT_MS = 4000;

  private static final String[][] TARGETS = {
    { "Telegram DC2", "149.154.167.51" },
    { "Telegram DC4", "149.154.167.91" },
    { "Telegram DC5", "91.108.56.130" },
    { "\u043a\u043e\u043d\u0442\u0440\u043e\u043b\u044c 1.1.1.1", "1.1.1.1" }
  };

  private TelegramReachability () { }

  public static void checkAsync () {
    Thread thread = new Thread(TelegramReachability::check, "telegram-reachability");
    thread.setDaemon(true);
    thread.start();
  }

  private static void check () {
    try {
      ConnectionLog.add("\u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0430 \u0441\u0435\u0442\u0438: TCP 443 \u043a \u0441\u0435\u0440\u0432\u0435\u0440\u0430\u043c Telegram\u2026");
      boolean telegramReachable = false;
      for (String[] target : TARGETS) {
        long startedAt = SystemClock.elapsedRealtime();
        boolean reachable = probe(target[1], 443, TIMEOUT_MS);
        long elapsed = SystemClock.elapsedRealtime() - startedAt;
        if (reachable && target[0].startsWith("Telegram")) {
          telegramReachable = true;
        }
        ConnectionLog.add("%s: %s (%d ms)", target[0],
          reachable ? "\u0434\u043e\u0441\u0442\u0443\u043f\u0435\u043d" : "\u041d\u0415\u0414\u041e\u0421\u0422\u0423\u041f\u0415\u041d",
          elapsed);
      }
      if (telegramReachable) {
        ConnectionLog.add("\u0441\u0435\u0442\u044c: \u0441\u0435\u0440\u0432\u0435\u0440\u044b Telegram \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u044b");
      } else {
        ConnectionLog.add("\u26a0 \u0441\u0435\u0440\u0432\u0435\u0440\u044b Telegram \u041d\u0415\u0414\u041e\u0421\u0422\u0423\u041f\u041d\u042b \u0438\u0437 \u044d\u0442\u043e\u0439 \u0441\u0435\u0442\u0438 \u2014 \u043d\u0443\u0436\u0435\u043d \u043f\u0440\u043e\u043a\u0441\u0438 \u0438\u043b\u0438 \u0441\u0432\u043e\u0439 \u0441\u0435\u0440\u0432\u0435\u0440");
      }
    } catch (Throwable t) {
      ConnectionLog.add("\u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0430 \u0441\u0435\u0442\u0438 \u0441\u043b\u043e\u043c\u0430\u043b\u0430\u0441\u044c: %s", t);
    }
  }

  private static boolean probe (String host, int port, int timeoutMs) {
    Socket socket = new Socket();
    try {
      socket.connect(new InetSocketAddress(host, port), timeoutMs);
      return true;
    } catch (Throwable t) {
      return false;
    } finally {
      try {
        socket.close();
      } catch (Throwable ignored) { }
    }
  }
}
