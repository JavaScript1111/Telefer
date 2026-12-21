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

import org.json.JSONObject;
import org.thunderdog.challegram.telegram.ConnectionLog;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Accounts and chats stored in our own Firebase Realtime Database
 * ({@code telefer-1e5bf}).
 *
 * <p>The official Firebase SDK is the primary transport. If the SDK cannot
 * deliver (no Google Play services, blocked endpoint, timeouts), the same
 * database is reached through its REST API, so the messenger keeps working.
 * Nothing here talks to Telegram.</p>
 */
public final class AuthManager {
  public static final String DB_URL = "https://telefer-1e5bf-default-rtdb.europe-west1.firebasedatabase.app";
  public static final String PROJECT_ID = "telefer-1e5bf";

  private static final String APP_ID = "1:1000000000000:android:telefer1e5bf00";
  private static final String API_KEY = "telefer-1e5bf-public";

  private static final long READ_TIMEOUT_MS = 12000;
  private static final int HTTP_TIMEOUT_MS = 12000;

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
  private static final ExecutorService IO = Executors.newCachedThreadPool();

  private interface ValueCallback {
    void onValue (@Nullable JSONObject value, @Nullable String error);
  }

  /** 0 = unknown, 1 = reachable, 2 = unreachable */
  private static volatile int databaseState;

  private static FirebaseApp app;
  private static FirebaseDatabase database;
  private static Context cachedContext;
  private static boolean sdkAvailable = true;

  private AuthManager () { }

  // Firebase SDK

  /** Initialises the official Firebase SDK for our project. Never throws. */
  public static synchronized void firebase (Context context) {
    if (cachedContext == null) {
      cachedContext = context.getApplicationContext();
    }
    if (app != null || !sdkAvailable) {
      return;
    }
    try {
      FirebaseOptions options = new FirebaseOptions.Builder()
        .setApplicationId(APP_ID)
        .setApiKey(API_KEY)
        .setProjectId(PROJECT_ID)
        .setDatabaseUrl(DB_URL)
        .build();
      app = FirebaseApp.initializeApp(cachedContext, options, "telefer");
      database = FirebaseDatabase.getInstance(app);
      ConnectionLog.add("Firebase SDK: \u0438\u043d\u0438\u0446\u0438\u0430\u043b\u0438\u0437\u0438\u0440\u043e\u0432\u0430\u043d, \u043f\u0440\u043e\u0435\u043a\u0442 %s", PROJECT_ID);
    } catch (Throwable t) {
      sdkAvailable = false;
      app = null;
      database = null;
      ConnectionLog.add("Firebase SDK \u043d\u0435\u0434\u043e\u0441\u0442\u0443\u043f\u0435\u043d (%s) \u2014 \u0440\u0430\u0431\u043e\u0442\u0430\u044e \u0447\u0435\u0440\u0435\u0437 REST", t);
    }
  }

  private static DatabaseReference ref (Context context, String path) {
    firebase(context);
    if (database == null) {
      throw new IllegalStateException("Firebase SDK is not available");
    }
    return database.getReference().child(path);
  }

  private static void read (final Context context, final String path, final ValueCallback callback) {
    if (!sdkAvailable || database == null) {
      restRead(context, path, callback);
      return;
    }
    final AtomicBoolean done = new AtomicBoolean();
    try {
      ref(context, path).addListenerForSingleValueEvent(new ValueEventListener() {
        @Override
        public void onDataChange (DataSnapshot snapshot) {
          if (done.compareAndSet(false, true)) {
            callback.onValue(snapshotToJson(snapshot), null);
          }
        }

        @Override
        public void onCancelled (DatabaseError error) {
          if (done.compareAndSet(false, true)) {
            ConnectionLog.add("Firebase SDK: \u0447\u0442\u0435\u043d\u0438\u0435 %s \u043e\u0442\u043c\u0435\u043d\u0435\u043d\u043e (%s) \u2014 \u043f\u0440\u043e\u0431\u0443\u044e REST",
              path, error != null ? error.getMessage() : "?");
            restRead(context, path, callback);
          }
        }
      });
      MAIN.postDelayed(() -> {
        if (done.compareAndSet(false, true)) {
          ConnectionLog.add("Firebase SDK: \u0442\u0430\u0439\u043c\u0430\u0443\u0442 \u0447\u0442\u0435\u043d\u0438\u044f %s \u2014 \u043f\u0440\u043e\u0431\u0443\u044e REST", path);
          restRead(context, path, callback);
        }
      }, READ_TIMEOUT_MS);
    } catch (Throwable t) {
      if (done.compareAndSet(false, true)) {
        ConnectionLog.add("Firebase SDK: \u0441\u0431\u043e\u0439 \u0447\u0442\u0435\u043d\u0438\u044f %s (%s) \u2014 \u043f\u0440\u043e\u0431\u0443\u044e REST", path, t);
        restRead(context, path, callback);
      }
    }
  }

  private static void write (final Context context, final String path, final Map<String, Object> value, final Callback callback) {
    if (!sdkAvailable || database == null) {
      restWrite(context, path, new JSONObject(value), callback);
      return;
    }
    try {
      ref(context, path).setValue(value, (error, reference) -> {
        if (error != null) {
          ConnectionLog.add("Firebase SDK: \u0437\u0430\u043f\u0438\u0441\u044c %s \u043d\u0435 \u0443\u0434\u0430\u043b\u0430\u0441\u044c (%s) \u2014 \u043f\u0440\u043e\u0431\u0443\u044e REST",
            path, error.getMessage());
          restWrite(context, path, new JSONObject(value), callback);
        } else {
          ConnectionLog.add("Firebase SDK: \u0437\u0430\u043f\u0438\u0441\u0430\u043d\u043e %s", path);
          callback.onComplete(null);
        }
      });
    } catch (Throwable t) {
      ConnectionLog.add("Firebase SDK: \u0441\u0431\u043e\u0439 \u0437\u0430\u043f\u0438\u0441\u0438 %s (%s) \u2014 \u043f\u0440\u043e\u0431\u0443\u044e REST", path, t);
      restWrite(context, path, new JSONObject(value), callback);
    }
  }

  @Nullable
  private static JSONObject snapshotToJson (@Nullable DataSnapshot snapshot) {
    if (snapshot == null || !snapshot.exists()) {
      return null;
    }
    try {
      Object value = snapshot.getValue();
      if (value instanceof Map) {
        return new JSONObject((Map<?, ?>) value);
      }
      if (value instanceof List) {
        Map<String, Object> indexed = new HashMap<>();
        int index = 0;
        for (Object item : (List<?>) value) {
          indexed.put(String.valueOf(index++), item);
        }
        return new JSONObject(indexed);
      }
      if (value != null) {
        JSONObject single = new JSONObject();
        single.put("value", value);
        return single;
      }
    } catch (Throwable ignored) { }
    return null;
  }

  // REST fallback (same database, used when the SDK cannot deliver)

  private static void restRead (final Context context, final String path, final ValueCallback callback) {
    IO.execute(() -> {
      JSONObject result = null;
      String error = null;
      try {
        String body = request(DB_URL + "/" + path + ".json", "GET", null);
        if (body != null && !body.trim().isEmpty() && !"null".equals(body.trim())) {
          result = new JSONObject(body);
        }
        ConnectionLog.add("Firebase REST: \u043f\u0440\u043e\u0447\u0438\u0442\u0430\u043d\u043e %s", path);
      } catch (Throwable t) {
        error = "network";
        ConnectionLog.add("Firebase REST: \u043e\u0448\u0438\u0431\u043a\u0430 \u0447\u0442\u0435\u043d\u0438\u044f %s (%s)", path, t);
      }
      final JSONObject value = result;
      final String err = error;
      MAIN.post(() -> callback.onValue(value, err));
    });
  }

  private static void restWrite (final Context context, final String path, final JSONObject value, final Callback callback) {
    IO.execute(() -> {
      String error = null;
      try {
        request(DB_URL + "/" + path + ".json", "PUT", value.toString());
        ConnectionLog.add("Firebase REST: \u0437\u0430\u043f\u0438\u0441\u0430\u043d\u043e %s", path);
      } catch (Throwable t) {
        error = "network";
        ConnectionLog.add("Firebase REST: \u043e\u0448\u0438\u0431\u043a\u0430 \u0437\u0430\u043f\u0438\u0441\u0438 %s (%s)", path, t);
      }
      final String err = error;
      MAIN.post(() -> callback.onComplete(err));
    });
  }

  @Nullable
  private static String request (String url, String method, @Nullable String body) throws Exception {
    HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
    connection.setRequestMethod(method);
    connection.setConnectTimeout(HTTP_TIMEOUT_MS);
    connection.setReadTimeout(HTTP_TIMEOUT_MS);
    if (body != null) {
      connection.setDoOutput(true);
      connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
      try (OutputStream os = connection.getOutputStream()) {
        os.write(body.getBytes(StandardCharsets.UTF_8));
      }
    }
    int code = connection.getResponseCode();
    InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
    StringBuilder sb = new StringBuilder();
    if (stream != null) {
      try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
        String line;
        while ((line = reader.readLine()) != null) {
          sb.append(line);
        }
      }
    }
    connection.disconnect();
    if (code >= 400) {
      throw new IllegalStateException("HTTP " + code + ": " + sb);
    }
    return sb.toString();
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

  // Code login (our own servers: username + password + two-step password + code)

  /** Result of asking our server for a login code. */
  public interface CodeCallback {
    /** code is null when it could not be created; error is one of: network, wrongPassword */
    void onCode (@Nullable String code, @Nullable String error);
  }

  private static String generateCode () {
    return String.valueOf(100000 + (int) (Math.random() * 900000));
  }

  /**
   * Creates (or re-creates) a login code for the account, registering it on the
   * first attempt: username + password + optional two-step password.
   */
  public static void requestCode (Context context, final String username, final String password,
                                  @Nullable final String password2, final CodeCallback callback) {
    final Context appContext = context.getApplicationContext();
    final String passHash = hash(username, password);
    final String pass2Hash = password2 != null && !password2.isEmpty() ? hash(username, password2) : null;
    read(appContext, "users/" + username, (user, error) -> {
      if (error != null) {
        callback.onCode(null, "network");
        return;
      }
      if (user == null) {
        // First time: register the account with this password
        Map<String, Object> account = new HashMap<>();
        account.put("name", username);
        account.put("pass", passHash);
        if (pass2Hash != null) {
          account.put("pass2", pass2Hash);
        }
        account.put("created", System.currentTimeMillis());
        write(appContext, "users/" + username, account, writeError -> {
          if (writeError != null) {
            callback.onCode(null, writeError);
          } else {
            putCode(appContext, username, callback);
          }
        });
        return;
      }
      if (!passHash.equals(user.optString("pass", ""))) {
        callback.onCode(null, "wrongPassword");
        return;
      }
      String storedPass2 = user.optString("pass2", "");
      if (!storedPass2.isEmpty() && (pass2Hash == null || !storedPass2.equals(pass2Hash))) {
        callback.onCode(null, "wrongPassword2");
        return;
      }
      if (storedPass2.isEmpty() && pass2Hash != null) {
        // Enabling the two-step password for an existing account
        ref(appContext, "users/" + username + "/pass2").setValue(pass2Hash);
      }
      putCode(appContext, username, callback);
    });
  }

  private static void putCode (final Context context, final String username, final CodeCallback callback) {
    final String code = generateCode();
    Map<String, Object> entry = new HashMap<>();
    entry.put("code", code);
    entry.put("ts", System.currentTimeMillis());
    write(context, "codes/" + username, entry, error -> {
      if (error != null) {
        callback.onCode(null, error);
      } else {
        ConnectionLog.add("Firebase: \u043a\u043e\u0434 \u0432\u0445\u043e\u0434\u0430 \u0441\u043e\u0437\u0434\u0430\u043d \u0434\u043b\u044f %s", username);
        callback.onCode(code, null);
      }
    });
  }

  /** Verifies the code and signs in. error: null, wrongCode, noUser, network */
  public static void loginWithCode (Context context, final String username, final String password,
                                    @Nullable final String password2, final String code, final Callback callback) {
    final Context appContext = context.getApplicationContext();
    read(appContext, "codes/" + username, (entry, error) -> {
      if (error != null) {
        callback.onComplete("network");
        return;
      }
      if (entry == null || !code.equals(entry.optString("code", ""))) {
        callback.onComplete("wrongCode");
        return;
      }
      read(appContext, "users/" + username, (user, userError) -> {
        if (userError != null) {
          callback.onComplete(userError);
          return;
        }
        if (user == null) {
          callback.onComplete("noUser");
          return;
        }
        if (!hash(username, password).equals(user.optString("pass", ""))) {
          callback.onComplete("wrongPass");
          return;
        }
        String storedPass2 = user.optString("pass2", "");
        if (!storedPass2.isEmpty()) {
          String pass2Hash = password2 != null && !password2.isEmpty() ? hash(username, password2) : null;
          if (pass2Hash == null || !storedPass2.equals(pass2Hash)) {
            callback.onComplete("wrongPassword2");
            return;
          }
        }
        String name = user.optString("name", username);
        saveSession(appContext, username, name != null && !name.isEmpty() ? name : username);
        ref(appContext, "codes/" + username).removeValue(null);
        ConnectionLog.add("Firebase: \u0432\u0445\u043e\u0434 \u0432\u044b\u043f\u043e\u043b\u043d\u0435\u043d \u2014 %s", username);
        callback.onComplete(null);
      });
    });
  }


  public static void register (Context context, String name, String username, String password, Callback callback) {
    final Context appContext = context.getApplicationContext();
    read(appContext, "users/" + username, (value, error) -> {
      if (error != null) {
        callback.onComplete(error);
        return;
      }
      if (value != null) {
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
    read(appContext, "users/" + username, (value, error) -> {
      if (error != null) {
        callback.onComplete(error);
        return;
      }
      if (value == null) {
        callback.onComplete("noUser");
        return;
      }
      String stored = value.optString("pass", "");
      if (!stored.equals(hash(username, password))) {
        callback.onComplete("wrongPass");
        return;
      }
      String name = value.optString("name", username);
      saveSession(appContext, username, name);
      callback.onComplete(null);
    });
  }

  // Chats

  public static void fetchMessages (String dialogId, MessagesCallback callback) {
    final Context appContext = contextFallback();
    read(appContext, "messages/" + dialogId, (value, error) -> {
      if (error != null) {
        callback.onMessages(null, error);
        return;
      }
      List<Message> messages = new ArrayList<>();
      if (value != null) {
        Iterator<String> keys = value.keys();
        while (keys.hasNext()) {
          String id = keys.next();
          JSONObject item = value.optJSONObject(id);
          if (item == null) {
            continue;
          }
          String text = item.optString("t", null);
          if (text == null) {
            continue;
          }
          messages.add(new Message(id, item.optString("u", null), item.optString("n", null), text, item.optLong("ts", 0)));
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
    read(appContext, "userDialogs/" + me, (value, error) -> {
      if (error != null) {
        callback.onDialogs(null, error);
        return;
      }
      List<Dialog> dialogs = new ArrayList<>();
      if (value != null) {
        Iterator<String> keys = value.keys();
        while (keys.hasNext()) {
          String id = keys.next();
          JSONObject item = value.optJSONObject(id);
          if (item == null) {
            continue;
          }
          dialogs.add(new Dialog(
            id,
            item.optString("title", id),
            item.optString("last", ""),
            item.optString("peer", null),
            item.optLong("ts", 0)
          ));
        }
      }
      dialogs.sort((a, b) -> Long.compare(b.time, a.time));
      callback.onDialogs(dialogs, null);
    });
  }

  public static void fetchUsers (UsersCallback callback) {
    Context context = cachedContext;
    if (context == null) {
      callback.onUsers(new ArrayList<>(), null);
      return;
    }
    read(context, "users", (value, error) -> {
      if (error != null) {
        callback.onUsers(null, error);
        return;
      }
      List<User> users = new ArrayList<>();
      if (value != null) {
        Iterator<String> keys = value.keys();
        while (keys.hasNext()) {
          String username = keys.next();
          JSONObject item = value.optJSONObject(username);
          users.add(new User(username, item != null ? item.optString("name", "") : ""));
        }
      }
      users.sort((a, b) -> a.username.compareTo(b.username));
      callback.onUsers(users, null);
    });
  }

  private static Context contextFallback () {
    if (cachedContext == null) {
      throw new IllegalStateException("AuthManager.firebase() must be called first");
    }
    return cachedContext;
  }

  /** Makes sure both sides have an inbox entry for the dialog. Best effort. */
  public static void ensureDialogAsync (Context context, String dialogId, String peerUsername, String peerTitle) {
    final Context appContext = context.getApplicationContext();
    String me = username(appContext);
    String myName = displayName(appContext);
    if (me == null || peerUsername == null) {
      return;
    }
    read(appContext, "userDialogs/" + me + "/" + dialogId, (value, error) -> {
      if (error == null && value == null) {
        putInbox(appContext, me, dialogId, peerTitle, "", 0, peerUsername);
      }
    });
    read(appContext, "userDialogs/" + peerUsername + "/" + dialogId, (value, error) -> {
      if (error == null && value == null) {
        putInbox(appContext, peerUsername, dialogId, myName != null ? myName : me, "", 0, me);
      }
    });
  }

  public static void sendMessage (Context context, String dialogId, String peerUsername, String peerTitle, String text, Callback callback) {
    final Context appContext = context.getApplicationContext();
    String me = username(appContext);
    String myName = displayName(appContext);
    long ts = System.currentTimeMillis();
    Map<String, Object> message = new HashMap<>();
    message.put("u", me);
    message.put("n", myName);
    message.put("t", text);
    message.put("ts", ts);
    final Runnable delivered = () -> {
      putInbox(appContext, me, dialogId, peerTitle, text, ts, peerUsername);
      putInbox(appContext, peerUsername, dialogId, myName != null ? myName : me, text, ts, me);
      callback.onComplete(null);
    };
    if (sdkAvailable && database != null) {
      try {
        database.getReference().child("messages").child(dialogId).push().setValue(message, (error, reference) -> {
          if (error != null) {
            ConnectionLog.add("Firebase SDK: \u0441\u043e\u043e\u0431\u0449\u0435\u043d\u0438\u0435 \u043d\u0435 \u043e\u0442\u043f\u0440\u0430\u0432\u043b\u0435\u043d\u043e (%s) \u2014 \u043f\u0440\u043e\u0431\u0443\u044e REST", error.getMessage());
            restPush(appContext, dialogId, new JSONObject(message), callback, delivered);
          } else {
            ConnectionLog.add("Firebase SDK: \u0441\u043e\u043e\u0431\u0449\u0435\u043d\u0438\u0435 \u043e\u0442\u043f\u0440\u0430\u0432\u043b\u0435\u043d\u043e");
            delivered.run();
          }
        });
        return;
      } catch (Throwable t) {
        ConnectionLog.add("Firebase SDK: \u0441\u0431\u043e\u0439 \u043e\u0442\u043f\u0440\u0430\u0432\u043a\u0438 (%s) \u2014 \u043f\u0440\u043e\u0431\u0443\u044e REST", t);
      }
    }
    restPush(appContext, dialogId, new JSONObject(message), callback, delivered);
  }

  private static void restPush (final Context context, final String dialogId, final JSONObject message, final Callback callback, final Runnable delivered) {
    IO.execute(() -> {
      String error = null;
      try {
        request(DB_URL + "/messages/" + dialogId + ".json", "POST", message.toString());
        ConnectionLog.add("Firebase REST: \u0441\u043e\u043e\u0431\u0449\u0435\u043d\u0438\u0435 \u043e\u0442\u043f\u0440\u0430\u0432\u043b\u0435\u043d\u043e");
      } catch (Throwable t) {
        error = "network";
        ConnectionLog.add("Firebase REST: \u043e\u0448\u0438\u0431\u043a\u0430 \u043e\u0442\u043f\u0440\u0430\u0432\u043a\u0438 (%s)", t);
      }
      final String err = error;
      MAIN.post(() -> {
        if (err == null) {
          delivered.run();
        } else {
          callback.onComplete(err);
        }
      });
    });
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
    write(context, "userDialogs/" + owner + "/" + dialogId, entry, error -> {
      if (error != null) {
        ConnectionLog.add("Firebase: \u043d\u0435 \u043e\u0431\u043d\u043e\u0432\u0438\u043b\u0441\u044f \u0441\u043f\u0438\u0441\u043e\u043a \u0447\u0430\u0442\u043e\u0432 (%s)", error);
      }
    });
  }

  /** Verifies that our Firebase database is reachable; the result goes to the on-screen log. */
  /** State of our own servers: 0 unknown, 1 reachable, 2 unreachable. */
  public static int databaseState () {
    return databaseState;
  }

  /** Short label of our servers for the UI. */
  public static String databaseStateLabel () {
    switch (databaseState) {
      case 1:
        return "\u043d\u0430\u0448\u0438 \u0441\u0435\u0440\u0432\u0435\u0440\u044b: \u043e\u043a";
      case 2:
        return "\u043d\u0430\u0448\u0438 \u0441\u0435\u0440\u0432\u0435\u0440\u044b: \u043d\u0435\u0442 \u0441\u0432\u044f\u0437\u0438";
      default:
        return "\u043d\u0430\u0448\u0438 \u0441\u0435\u0440\u0432\u0435\u0440\u044b: \u043f\u0440\u043e\u0432\u0435\u0440\u043a\u0430\u2026";
    }
  }

  public static void probe (Context context) {
    final Context appContext = context.getApplicationContext();
    ConnectionLog.add("Firebase: \u043f\u0440\u043e\u0432\u0435\u0440\u044f\u044e \u0431\u0430\u0437\u0443 %s\u2026", PROJECT_ID);
    read(appContext, "users", (value, error) -> {
      if (error != null) {
        databaseState = 2;
        ConnectionLog.add("Firebase: \u0411\u0410\u0417\u0410 \u041d\u0415\u0414\u041e\u0421\u0422\u0423\u041f\u041d\u0410 \u2014 %s", error);
      } else {
        databaseState = 1;
        int count = value != null ? value.length() : 0;
        ConnectionLog.add("Firebase: \u0431\u0430\u0437\u0430 \u0434\u043e\u0441\u0442\u0443\u043f\u043d\u0430, \u0430\u043a\u043a\u0430\u0443\u043d\u0442\u043e\u0432: %d", count);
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
