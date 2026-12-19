/*
 * This file is a part of Telefer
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

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Registration/login backed by the project's Firebase Realtime Database.
 * An account consists of a name, a username and an ordinary password;
 * the password is stored salted-SHA-256 hashed under the "pass" field.
 */
public final class AuthManager {
  public static final String DB_URL = "https://telefer-1e5bf-default-rtdb.europe-west1.firebasedatabase.app";

  /** error is null on success, otherwise one of: taken, noUser, wrongPass, network */
  public interface Callback {
    void onComplete (@Nullable String error);
  }

  /** error is null on success, otherwise "network" */
  public interface MessagesCallback {
    void onMessages (@Nullable List<Message> messages, @Nullable String error);
  }

  public static final class Message {
    public final String id;
    public final String username;
    public final String name;
    public final String text;
    public final long time;

    public Message (String id, String username, String name, String text, long time) {
      this.id = id;
      this.username = username;
      this.name = name;
      this.text = text;
      this.time = time;
    }
  }

  private static final String PREFS = "telefer_auth";
  private static final String KEY_LOGGED_IN = "loggedIn";
  private static final String KEY_USERNAME = "username";
  private static final String KEY_NAME = "name";

  private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
  private static final Handler MAIN = new Handler(Looper.getMainLooper());

  private AuthManager () { }

  private static SharedPreferences prefs (Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
  }

  public static boolean isLoggedIn (Context context) {
    return prefs(context).getBoolean(KEY_LOGGED_IN, false);
  }

  @Nullable
  public static String username (Context context) {
    return prefs(context).getString(KEY_USERNAME, null);
  }

  @Nullable
  public static String displayName (Context context) {
    return prefs(context).getString(KEY_NAME, null);
  }

  public static void register (Context context, String name, String username, String password, Callback callback) {
    final Context appContext = context.getApplicationContext();
    EXECUTOR.execute(() -> {
      String error = null;
      try {
        if (getUser(username) != null) {
          error = "taken";
        } else {
          JSONObject user = new JSONObject();
          user.put("name", name);
          user.put("pass", hash(username, password));
          user.put("created", System.currentTimeMillis());
          putUser(username, user);
        }
      } catch (Exception e) {
        error = "network";
      }
      if (error == null) {
        saveSession(appContext, username, name);
      }
      final String result = error;
      MAIN.post(() -> callback.onComplete(result));
    });
  }

  public static void login (Context context, String username, String password, Callback callback) {
    final Context appContext = context.getApplicationContext();
    EXECUTOR.execute(() -> {
      String error = null;
      String name = null;
      try {
        JSONObject user = getUser(username);
        if (user == null) {
          error = "noUser";
        } else if (!hash(username, password).equals(user.optString("pass", ""))) {
          error = "wrongPass";
        } else {
          name = user.optString("name", username);
        }
      } catch (Exception e) {
        error = "network";
      }
      if (error == null) {
        saveSession(appContext, username, name != null ? name : username);
      }
      final String result = error;
      MAIN.post(() -> callback.onComplete(result));
    });
  }

  public static void logout (Context context) {
    prefs(context).edit().clear().apply();
  }

  // Chat messages, stored under /messages in the same database

  public static void fetchMessages (MessagesCallback callback) {
    EXECUTOR.execute(() -> {
      List<Message> messages = null;
      String error = null;
      try {
        String body = request(DB_URL + "/messages.json?limitToLast=100", "GET", null);
        messages = parseMessages(body);
      } catch (Exception e) {
        error = "network";
      }
      final List<Message> result = messages;
      final String err = error;
      MAIN.post(() -> callback.onMessages(err == null ? result : null, err));
    });
  }

  public static void sendMessage (Context context, String text, Callback callback) {
    final Context appContext = context.getApplicationContext();
    EXECUTOR.execute(() -> {
      String error = null;
      try {
        JSONObject message = new JSONObject();
        message.put("u", username(appContext));
        message.put("n", displayName(appContext));
        message.put("t", text);
        message.put("ts", System.currentTimeMillis());
        request(DB_URL + "/messages.json", "POST", message.toString());
      } catch (Exception e) {
        error = "network";
      }
      final String result = error;
      MAIN.post(() -> callback.onComplete(result));
    });
  }

  private static List<Message> parseMessages (String body) throws Exception {
    List<Message> messages = new ArrayList<>();
    if (body == null || body.trim().isEmpty() || "null".equals(body.trim())) {
      return messages;
    }
    JSONObject root = new JSONObject(body);
    Iterator<String> keys = root.keys();
    while (keys.hasNext()) {
      String id = keys.next();
      JSONObject item = root.optJSONObject(id);
      if (item == null) {
        continue;
      }
      messages.add(new Message(
        id,
        item.optString("u", ""),
        item.optString("n", ""),
        item.optString("t", ""),
        item.optLong("ts", 0)
      ));
    }
    messages.sort(Comparator.comparingLong((Message m) -> m.time).thenComparing(m -> m.id));
    return messages;
  }

  private static void saveSession (Context context, String username, String name) {
    prefs(context).edit()
      .putBoolean(KEY_LOGGED_IN, true)
      .putString(KEY_USERNAME, username)
      .putString(KEY_NAME, name)
      .apply();
  }

  // Firebase Realtime Database REST API

  @Nullable
  private static JSONObject getUser (String username) throws Exception {
    String body = request(DB_URL + "/users/" + username + ".json", "GET", null);
    if (body == null || body.trim().isEmpty() || "null".equals(body.trim())) {
      return null;
    }
    return new JSONObject(body);
  }

  private static void putUser (String username, JSONObject user) throws Exception {
    request(DB_URL + "/users/" + username + ".json", "PUT", user.toString());
  }

  @Nullable
  private static String request (String url, String method, @Nullable String body) throws Exception {
    HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
    try {
      conn.setRequestMethod(method);
      conn.setConnectTimeout(10_000);
      conn.setReadTimeout(15_000);
      if (body != null) {
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream out = conn.getOutputStream()) {
          out.write(body.getBytes(StandardCharsets.UTF_8));
        }
      }
      int code = conn.getResponseCode();
      InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
      String response = readAll(stream);
      if (code / 100 != 2) {
        throw new IOException("HTTP " + code);
      }
      return response;
    } finally {
      conn.disconnect();
    }
  }

  private static String readAll (@Nullable InputStream stream) throws Exception {
    if (stream == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
      String line;
      while ((line = reader.readLine()) != null) {
        sb.append(line);
      }
    }
    return sb.toString();
  }

  private static String hash (String username, String password) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] bytes = digest.digest(("telefer:" + username + ":" + password).getBytes(StandardCharsets.UTF_8));
      StringBuilder sb = new StringBuilder(bytes.length * 2);
      for (byte b : bytes) {
        sb.append(Character.forDigit((b >> 4) & 0xF, 16));
        sb.append(Character.forDigit(b & 0xF, 16));
      }
      return sb.toString();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }
}
