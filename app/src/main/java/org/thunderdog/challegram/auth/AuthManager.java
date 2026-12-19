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

  /** error is null on success, otherwise "network" */
  public interface DialogsCallback {
    void onDialogs (@Nullable List<Dialog> dialogs, @Nullable String error);
  }

  /** error is null on success, otherwise "network" */
  public interface UsersCallback {
    void onUsers (@Nullable List<User> users, @Nullable String error);
  }

  public static final class Dialog {
    public final String id;
    public final String title;
    public final String lastMessage;
    public final String peer;
    public final long time;

    public Dialog (String id, String title, String lastMessage, String peer, long time) {
      this.id = id;
      this.title = title;
      this.lastMessage = lastMessage;
      this.peer = peer;
      this.time = time;
    }
  }

  public static final class User {
    public final String username;
    public final String name;

    public User (String username, String name) {
      this.username = username;
      this.name = name;
    }
  }

  /** Deterministic id of a private dialog between two usernames. */
  public static String privateDialogId (String a, String b) {
    return a.compareTo(b) <= 0 ? "dm_" + a + "_" + b : "dm_" + b + "_" + a;
  }

  private static final String PREFS = "telefer_auth";
  private static final String KEY_LOGGED_IN = "loggedIn";
  private static final String KEY_USERNAME = "username";
  private static final String KEY_NAME = "name";
  private static final String KEY_LAST_USERNAME = "lastUsername";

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
    SharedPreferences preferences = prefs(context);
    String lastUsername = preferences.getString(KEY_LAST_USERNAME, null);
    preferences.edit().clear().apply();
    if (lastUsername != null) {
      preferences.edit().putString(KEY_LAST_USERNAME, lastUsername).apply();
    }
  }

  /** Username of the last account on this device, kept after logout so the login form can prefill it. */
  @Nullable
  public static String lastUsername (Context context) {
    return prefs(context).getString(KEY_LAST_USERNAME, null);
  }

  // Chat messages, stored under /messages in the same database

  public static void fetchMessages (String dialogId, MessagesCallback callback) {
    EXECUTOR.execute(() -> {
      List<Message> messages = null;
      String error = null;
      try {
        String body = request(DB_URL + "/messages/" + dialogId + ".json?limitToLast=100", "GET", null);
        messages = parseMessages(body);
      } catch (Exception e) {
        error = "network";
      }
      final List<Message> result = messages;
      final String err = error;
      MAIN.post(() -> callback.onMessages(err == null ? result : null, err));
    });
  }

  public static void fetchDialogs (Context context, DialogsCallback callback) {
    final Context appContext = context.getApplicationContext();
    EXECUTOR.execute(() -> {
      List<Dialog> dialogs = null;
      String error = null;
      try {
        String me = username(appContext);
        if (me == null) {
          dialogs = new ArrayList<>();
        } else {
          String body = request(DB_URL + "/userDialogs/" + me + ".json", "GET", null);
          dialogs = parseDialogs(body);
        }
      } catch (Exception e) {
        error = "network";
      }
      final List<Dialog> result = dialogs;
      final String err = error;
      MAIN.post(() -> callback.onDialogs(err == null ? result : null, err));
    });
  }

  public static void fetchUsers (UsersCallback callback) {
    EXECUTOR.execute(() -> {
      List<User> users = null;
      String error = null;
      try {
        String body = request(DB_URL + "/users.json", "GET", null);
        users = parseUsers(body);
      } catch (Exception e) {
        error = "network";
      }
      final List<User> result = users;
      final String err = error;
      MAIN.post(() -> callback.onUsers(err == null ? result : null, err));
    });
  }

  /** Makes sure both sides have an inbox entry for the dialog. Best effort. */
  public static void ensureDialogAsync (Context context, String dialogId, String peerUsername, String peerTitle) {
    final Context appContext = context.getApplicationContext();
    EXECUTOR.execute(() -> {
      try {
        String me = username(appContext);
        String myName = displayName(appContext);
        if (me == null || peerUsername == null) {
          return;
        }
        String mine = request(DB_URL + "/userDialogs/" + me + "/" + dialogId + ".json", "GET", null);
        if (mine == null || "null".equals(mine.trim())) {
          putInbox(me, dialogId, peerTitle, "", 0, peerUsername);
        }
        String theirs = request(DB_URL + "/userDialogs/" + peerUsername + "/" + dialogId + ".json", "GET", null);
        if (theirs == null || "null".equals(theirs.trim())) {
          putInbox(peerUsername, dialogId, myName != null ? myName : me, "", 0, me);
        }
      } catch (Exception ignored) {
        // best effort: the inbox is refreshed again on the next message
      }
    });
  }

  public static void sendMessage (Context context, String dialogId, String peerUsername, String peerTitle, String text, Callback callback) {
    final Context appContext = context.getApplicationContext();
    EXECUTOR.execute(() -> {
      String error = null;
      try {
        String me = username(appContext);
        String myName = displayName(appContext);
        long ts = System.currentTimeMillis();
        JSONObject message = new JSONObject();
        message.put("u", me);
        message.put("n", myName);
        message.put("t", text);
        message.put("ts", ts);
        request(DB_URL + "/messages/" + dialogId + ".json", "POST", message.toString());
        // Best effort: update the conversation list for both sides.
        try {
          putInbox(me, dialogId, peerTitle, text, ts, peerUsername);
          putInbox(peerUsername, dialogId, myName != null ? myName : me, text, ts, me);
        } catch (Exception ignored) {
          // the message itself was delivered
        }
      } catch (Exception e) {
        error = "network";
      }
      final String result = error;
      MAIN.post(() -> callback.onComplete(result));
    });
  }

  private static void putInbox (String owner, String dialogId, String title, String last, long ts, String peer) throws Exception {
    JSONObject entry = new JSONObject();
    entry.put("title", title);
    entry.put("last", last);
    entry.put("ts", ts);
    entry.put("peer", peer);
    request(DB_URL + "/userDialogs/" + owner + "/" + dialogId + ".json", "PUT", entry.toString());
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

  private static List<Dialog> parseDialogs (String body) throws Exception {
    List<Dialog> dialogs = new ArrayList<>();
    if (body == null || body.trim().isEmpty() || "null".equals(body.trim())) {
      return dialogs;
    }
    JSONObject root = new JSONObject(body);
    Iterator<String> keys = root.keys();
    while (keys.hasNext()) {
      String id = keys.next();
      JSONObject item = root.optJSONObject(id);
      if (item == null) {
        continue;
      }
      dialogs.add(new Dialog(
        id,
        item.optString("title", ""),
        item.optString("last", ""),
        item.optString("peer", ""),
        item.optLong("ts", 0)
      ));
    }
    dialogs.sort(Comparator.comparingLong((Dialog d) -> d.time).reversed());
    return dialogs;
  }

  private static List<User> parseUsers (String body) throws Exception {
    List<User> users = new ArrayList<>();
    if (body == null || body.trim().isEmpty() || "null".equals(body.trim())) {
      return users;
    }
    JSONObject root = new JSONObject(body);
    Iterator<String> keys = root.keys();
    while (keys.hasNext()) {
      String uname = keys.next();
      JSONObject item = root.optJSONObject(uname);
      if (item == null) {
        continue;
      }
      users.add(new User(uname, item.optString("name", "")));
    }
    users.sort((a, b) -> a.username.compareTo(b.username));
    return users;
  }

  private static void saveSession (Context context, String username, String name) {
    prefs(context).edit()
      .putBoolean(KEY_LOGGED_IN, true)
      .putString(KEY_USERNAME, username)
      .putString(KEY_NAME, name)
      .putString(KEY_LAST_USERNAME, username)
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
