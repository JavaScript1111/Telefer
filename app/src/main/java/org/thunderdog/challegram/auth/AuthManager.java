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

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import org.thunderdog.challegram.telegram.ConnectionLog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Accounts and chats stored in our own Firebase Realtime Database
 * ({@code telefer-1e5bf}) through the official Firebase SDK.
 *
 * <p>Nothing here talks to Telegram: the database is the only server.</p>
 */
public final class AuthManager {
  public static final String DB_URL = "https://telefer-1e5bf-default-rtdb.europe-west1.firebasedatabase.app";
  public static final String PROJECT_ID = "telefer-1e5bf";

  // Firebase app credentials for this project. The Realtime Database is used
  // with public rules, so only the project id and the database url matter for
  // data access; the app id / api key identify the client app.
  private static final String APP_ID = "1:0:android:telefer1e5bf";
  private static final String API_KEY = "telefer-1e5bf";

  private static final long READ_TIMEOUT_MS = 10000;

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

  private static final Handler MAIN = new Handler(Looper.getMainLooper());

  /**
   * Result of a single read: either a snapshot or an error
   * ({@code null} snapshot + non-null error).
   */
  private interface ValueCallback {
    void onValue (@Nullable DataSnapshot snapshot, @Nullable String error);
  }

  private static FirebaseApp app;
  private static FirebaseDatabase database;

  private AuthManager () { }

  // Firebase SDK

  /** Initialises the official Firebase SDK for our project. Safe to call from any thread. */
  public static synchronized FirebaseApp firebase (Context context) {
    if (app == null) {
      FirebaseOptions options = new FirebaseOptions.Builder()
        .setApplicationId(APP_ID)
        .setApiKey(API_KEY)
        .setProjectId(PROJECT_ID)
        .setDatabaseUrl(DB_URL)
        .build();
      app = FirebaseApp.initializeApp(context.getApplicationContext(), options, "telefer");
      remember(context);
      ConnectionLog.add("Firebase SDK: инициализирован проект %s", PROJECT_ID);
    }
    return app;
  }

  private static synchronized DatabaseReference root (Context context) {
    if (database == null) {
      database = FirebaseDatabase.getInstance(firebase(context));
      ConnectionLog.add("Firebase SDK: база %s", DB_URL);
    }
    return database.getReference();
  }

  private static DatabaseReference ref (Context context, String path) {
    return root(context).child(path);
  }

  private static void read (Context context, String path, ValueCallback callback) {
    final DatabaseReference reference;
    try {
      reference = ref(context, path);
    } catch (Throwable t) {
      ConnectionLog.add("Firebase: не удалось открыть %s — %s", path, t);
      callback.onValue(null, "network");
      return;
    }
    final AtomicBoolean done = new AtomicBoolean();
    final ValueEventListener listener = new ValueEventListener() {
      @Override
      public void onDataChange (DataSnapshot snapshot) {
        if (done.compareAndSet(false, true)) {
          callback.onValue(snapshot, null);
        }
      }

      @Override
      public void onCancelled (DatabaseError error) {
        if (done.compareAndSet(false, true)) {
          ConnectionLog.add("Firebase: %s — %s", path, error != null ? error.getMessage() : "отменено");
          callback.onValue(null, "network");
        }
      }
    };
    reference.addListenerForSingleValueEvent(listener);
    MAIN.postDelayed(() -> {
      if (done.compareAndSet(false, true)) {
        ConnectionLog.add("Firebase: таймаут чтения %s", path);
        callback.onValue(null, "network");
      }
    }, READ_TIMEOUT_MS);
  }

  private static void write (Context context, String path, Map<String, Object> value, Callback callback) {
    try {
      ref(context, path).setValue(value, (error, reference) -> {
        if (error != null) {
          ConnectionLog.add("Firebase: ошибка записи %s — %s", path, error.getMessage());
          callback.onComplete("network");
        } else {
          ConnectionLog.add("Firebase: записано %s", path);
          callback.onComplete(null);
        }
      });
    } catch (Throwable t) {
      ConnectionLog.add("Firebase: сбой записи %s — %s", path, t);
      callback.onComplete("network");
    }
  }

  // Session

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

  /** Username of the last account on this device, kept after logout so the login form can prefill it. */
  @Nullable
  public static String lastUsername (Context context) {
    return prefs(context).getString(KEY_LAST_USERNAME, null);
  }

  public static void logout (Context context) {
    SharedPreferences preferences = prefs(context);
    String lastUsername = preferences.getString(KEY_LAST_USERNAME, null);
    preferences.edit().clear().apply();
    if (lastUsername != null) {
      preferences.edit().putString(KEY_LAST_USERNAME, lastUsername).apply();
    }
  }

  private static void saveSession (Context context, String username, String name) {
    prefs(context).edit()
      .putBoolean(KEY_LOGGED_IN, true)
      .putString(KEY_USERNAME, username)
      .putString(KEY_NAME, name)
      .putString(KEY_LAST_USERNAME, username)
      .apply();
  }

  // Registration / login

  public static void register (Context context, String name, String username, String password, Callback callback) {
    final Context appContext = context.getApplicationContext();
    read(appContext, "users/" + username, (snapshot, error) -> {
      if (error != null) {
        callback.onComplete(error);
        return;
      }
      if (snapshot != null && snapshot.exists()) {
        callback.onComplete("taken");
        return;
      }
      Map<String, Object> user = new HashMap<>();
      user.put("name", name);
      user.put("pass", hash(username, password));
      user.put("created", System.currentTimeMillis());
      write(appContext, "users/" + username, user, writeError -> {
        if (writeError == null) {
          saveSession(appContext, username, name);
        }
        callback.onComplete(writeError);
      });
    });
  }

  public static void login (Context context, String username, String password, Callback callback) {
    final Context appContext = context.getApplicationContext();
    read(appContext, "users/" + username, (snapshot, error) -> {
      if (error != null) {
        callback.onComplete(error);
        return;
      }
      if (snapshot == null || !snapshot.exists()) {
        callback.onComplete("noUser");
        return;
      }
      String stored = snapshot.child("pass").getValue(String.class);
      if (stored == null || !stored.equals(hash(username, password))) {
        callback.onComplete("wrongPass");
        return;
      }
      String name = snapshot.child("name").getValue(String.class);
      saveSession(appContext, username, name != null ? name : username);
      callback.onComplete(null);
    });
  }

  // Chats

  public static void fetchMessages (String dialogId, MessagesCallback callback) {
    final Context appContext = contextFallback();
    read(appContext, "messages/" + dialogId, (snapshot, error) -> {
      if (error != null) {
        callback.onMessages(null, error);
        return;
      }
      List<Message> messages = new ArrayList<>();
      if (snapshot != null && snapshot.exists()) {
        for (DataSnapshot item : snapshot.getChildren()) {
          String text = item.child("t").getValue(String.class);
          if (text == null) {
            continue;
          }
          Long time = item.child("ts").getValue(Long.class);
          messages.add(new Message(
            item.getKey(),
            item.child("u").getValue(String.class),
            item.child("n").getValue(String.class),
            text,
            time != null ? time : 0
          ));
        }
      }
      messages.sort((a, b) -> Long.compare(a.time, b.time));
      callback.onMessages(messages, null);
    });
  }

  public static void fetchDialogs (Context context, DialogsCallback callback) {
    final Context appContext = context.getApplicationContext();
    String me = username(appContext);
    if (me == null) {
      callback.onDialogs(new ArrayList<>(), null);
      return;
    }
    read(appContext, "userDialogs/" + me, (snapshot, error) -> {
      if (error != null) {
        callback.onDialogs(null, error);
        return;
      }
      List<Dialog> dialogs = new ArrayList<>();
      if (snapshot != null && snapshot.exists()) {
        for (DataSnapshot item : snapshot.getChildren()) {
          Long time = item.child("ts").getValue(Long.class);
          String title = item.child("title").getValue(String.class);
          dialogs.add(new Dialog(
            item.getKey(),
            title != null ? title : item.getKey(),
            item.child("last").getValue(String.class),
            item.child("peer").getValue(String.class),
            time != null ? time : 0
          ));
        }
      }
      dialogs.sort((a, b) -> Long.compare(b.time, a.time));
      callback.onDialogs(dialogs, null);
    });
  }

  public static void fetchUsers (UsersCallback callback) {
    read(contextFallback(), "users", (snapshot, error) -> {
      if (error != null || snapshot == null) {
        callback.onUsers(null, error != null ? error : "network");
        return;
      }
      List<User> users = new ArrayList<>();
      for (DataSnapshot item : snapshot.getChildren()) {
        String name = item.child("name").getValue(String.class);
        users.add(new User(item.getKey(), name != null ? name : ""));
      }
      users.sort((a, b) -> a.username.compareTo(b.username));
      callback.onUsers(users, null);
    });
  }

  /**
   * The Firebase SDK needs an application context; it is remembered on the
   * first initialisation so helpers without a Context argument can still use it.
   */
  private static Context cachedContext;

  private static void remember (Context context) {
    if (cachedContext == null) {
      cachedContext = context.getApplicationContext();
    }
  }

  private static Context contextFallback () {
    if (cachedContext == null) {
      throw new IllegalArgumentException("Firebase is not initialised yet");
    }
    return cachedContext;
  }

  /** Makes sure both sides have an inbox entry for the dialog. Best effort. */
  public static void ensureDialogAsync (Context context, String dialogId, String peerUsername, String peerTitle) {
    final Context appContext = context.getApplicationContext();
    remember(appContext);
    String me = username(appContext);
    String myName = displayName(appContext);
    if (me == null || peerUsername == null) {
      return;
    }
    read(appContext, "userDialogs/" + me + "/" + dialogId, (snapshot, error) -> {
      if (error == null && (snapshot == null || !snapshot.exists())) {
        putInbox(appContext, me, dialogId, peerTitle, "", 0, peerUsername);
      }
    });
    read(appContext, "userDialogs/" + peerUsername + "/" + dialogId, (snapshot, error) -> {
      if (error == null && (snapshot == null || !snapshot.exists())) {
        putInbox(appContext, peerUsername, dialogId, myName != null ? myName : me, "", 0, me);
      }
    });
  }

  public static void sendMessage (Context context, String dialogId, String peerUsername, String peerTitle, String text, Callback callback) {
    final Context appContext = context.getApplicationContext();
    remember(appContext);
    String me = username(appContext);
    String myName = displayName(appContext);
    long ts = System.currentTimeMillis();
    Map<String, Object> message = new HashMap<>();
    message.put("u", me);
    message.put("n", myName);
    message.put("t", text);
    message.put("ts", ts);
    try {
      ref(appContext, "messages/" + dialogId).push().setValue(message, (error, reference) -> {
        if (error != null) {
          ConnectionLog.add("Firebase: сообщение не отправлено — %s", error.getMessage());
          callback.onComplete("network");
          return;
        }
        putInbox(appContext, me, dialogId, peerTitle, text, ts, peerUsername);
        putInbox(appContext, peerUsername, dialogId, myName != null ? myName : me, text, ts, me);
        callback.onComplete(null);
      });
    } catch (Throwable t) {
      ConnectionLog.add("Firebase: сбой отправки — %s", t);
      callback.onComplete("network");
    }
  }

  private static void putInbox (Context context, String owner, String dialogId, String title, String last, long ts, String peer) {
    if (owner == null) {
      return;
    }
    Map<String, Object> entry = new HashMap<>();
    entry.put("title", title);
    entry.put("last", last);
    entry.put("ts", ts);
    entry.put("peer", peer);
    ref(context, "userDialogs/" + owner + "/" + dialogId).setValue(entry, (error, reference) -> {
      if (error != null) {
        ConnectionLog.add("Firebase: ошибка списка чатов — %s", error.getMessage());
      }
    });
  }

  /** Verifies that our Firebase database is reachable; result goes to the on-screen log. */
  public static void probe (Context context) {
    final Context appContext = context.getApplicationContext();
    remember(appContext);
    ConnectionLog.add("Firebase: проверяю базу %s…", PROJECT_ID);
    read(appContext, "users", (snapshot, error) -> {
      if (error != null) {
        ConnectionLog.add("Firebase: БАЗА НЕДОСТУПНА — %s", error);
      } else {
        long count = snapshot != null ? snapshot.getChildrenCount() : 0;
        ConnectionLog.add("Firebase: база доступна, аккаунтов в ней: %d", count);
      }
    });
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
