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

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

import org.thunderdog.challegram.R;

import java.util.Locale;

/**
 * Entry point of the app: sign in or register an account stored in the
 * project's Firebase Realtime Database (name + username + password).
 */
public class AuthActivity extends Activity {
  private static final int MODE_LOGIN = 0;
  private static final int MODE_REGISTER = 1;

  private int mode = MODE_LOGIN;
  private boolean busy;

  private EditText nameView;
  private EditText usernameView;
  private EditText passwordView;
  private TextView subtitleView;
  private TextView statusView;
  private TextView toggleView;
  private Button submitView;

  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (AuthManager.isLoggedIn(this)) {
      openDialogs();
      return;
    }
    boolean formOnly = getIntent() != null && getIntent().getBooleanExtra("form", false);
    if (!formOnly) {
      // First run: show Telegram's real intro screen first ("Start Messaging");
      // the fb_gate flag keeps MainActivity on the intro and routes its sign-in
      // step back to this form (username + password, our Firebase servers).
      startActivity(new Intent(this, org.thunderdog.challegram.MainActivity.class).putExtra("fb_gate", true));
      finish();
      return;
    }
    setContentView(R.layout.activity_auth);
    if (savedInstanceState != null) {
      mode = savedInstanceState.getInt("mode", MODE_LOGIN);
    }

    subtitleView = findViewById(R.id.authSubtitle);
    nameView = findViewById(R.id.authName);
    usernameView = findViewById(R.id.authUsername);
    passwordView = findViewById(R.id.authPassword);
    statusView = findViewById(R.id.authStatus);
    submitView = findViewById(R.id.authSubmit);
    toggleView = findViewById(R.id.authToggle);

    String lastUsername = AuthManager.lastUsername(this);
    if (lastUsername != null && !lastUsername.isEmpty()) {
      usernameView.setText(lastUsername);
    }

    submitView.setOnClickListener(v -> submit());
    toggleView.setOnClickListener(v -> {
      mode = mode == MODE_LOGIN ? MODE_REGISTER : MODE_LOGIN;
      passwordView.setText("");
      clearStatus();
      applyMode();
    });
    passwordView.setOnEditorActionListener((v, actionId, event) -> {
      if (actionId == EditorInfo.IME_ACTION_DONE) {
        submit();
        return true;
      }
      return false;
    });

    applyMode();
  }

  @Override
  protected void onSaveInstanceState (Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putInt("mode", mode);
  }

  private void applyMode () {
    boolean register = mode == MODE_REGISTER;
    nameView.setVisibility(register ? View.VISIBLE : View.GONE);
    subtitleView.setText(register ? R.string.auth_subtitle_register : R.string.auth_subtitle_login);
    submitView.setText(register ? R.string.auth_btn_register : R.string.auth_btn_login);
    toggleView.setText(register ? R.string.auth_to_login : R.string.auth_to_register);
  }

  private void submit () {
    if (busy) {
      return;
    }
    clearStatus();

    String name = nameView.getText().toString().trim();
    String username = usernameView.getText().toString().trim().toLowerCase(Locale.ROOT);
    String password = passwordView.getText().toString();

    if (TextUtils.isEmpty(username) || TextUtils.isEmpty(password) || (mode == MODE_REGISTER && TextUtils.isEmpty(name))) {
      showStatus(R.string.auth_err_empty_fields);
      return;
    }
    if (username.length() < 3 || username.length() > 32 || !username.matches("[a-z0-9_]+")) {
      showStatus(R.string.auth_err_bad_username);
      return;
    }
    if (mode == MODE_REGISTER && password.length() < 4) {
      showStatus(R.string.auth_err_short_password);
      return;
    }

    busy = true;
    submitView.setEnabled(false);
    statusView.setTextColor(0xFF888888);
    statusView.setText(R.string.auth_wait);
    statusView.setVisibility(View.VISIBLE);

    AuthManager.Callback callback = error -> {
      if (isFinishing() || isDestroyed()) {
        return;
      }
      busy = false;
      submitView.setEnabled(true);
      if (error == null) {
        openDialogs();
        return;
      }
      clearStatus();
      Integer resId = errorResId(error);
      if (resId != null) {
        showStatus(resId);
      }
    };

    if (mode == MODE_REGISTER) {
      AuthManager.register(this, name, username, password, callback);
    } else {
      AuthManager.login(this, username, password, callback);
    }
  }

  @Nullable
  private static Integer errorResId (String error) {
    switch (error) {
      case "taken": return R.string.auth_err_taken;
      case "noUser": return R.string.auth_err_no_user;
      case "wrongPass": return R.string.auth_err_wrong_pass;
      case "network": return R.string.auth_err_network;
      default: return null;
    }
  }

  private void showStatus (@StringRes int resId) {
    statusView.setTextColor(0xFFC62828);
    statusView.setText(resId);
    statusView.setVisibility(View.VISIBLE);
  }

  private void clearStatus () {
    statusView.setVisibility(View.GONE);
  }

  private void openDialogs () {
    Intent intent = new Intent(this, DialogsActivity.class);
    // Drop the intro/registration activities below: the chats list becomes
    // the root of the task after a successful sign in.
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    startActivity(intent);
    finish();
  }
}
