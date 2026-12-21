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
import android.content.Intent;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import org.thunderdog.challegram.R;
import org.thunderdog.challegram.telegram.ConnectionLog;
import org.thunderdog.challegram.tool.UI;

/**
 * Sign-in to our own accounts (Firebase). Four fields only:
 * username, password, additional (two-step) password and the code.
 * No phone number is ever asked: the account lives on our servers.
 */
public class AuthActivity extends Activity implements View.OnClickListener {
  private EditText usernameView;
  private EditText passwordView;
  private EditText password2View;
  private EditText codeView;
  private TextView statusView;
  private Button submitView;
  private TextView getCodeView;

  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    AuthManager.firebase(this);
    ConnectionLog.add("\u0437\u0430\u043f\u0443\u0441\u043a: %s, \u0441\u0435\u0440\u0432\u0435\u0440\u044b \u2014 Firebase %s",
      org.thunderdog.challegram.BuildConfig.PROJECT_NAME, AuthManager.PROJECT_ID);

    if (AuthManager.isLoggedIn(this)) {
      openDialogs();
      return;
    }

    setContentView(R.layout.activity_auth);
    LogOverlay.install(this);

    usernameView = findViewById(R.id.authUsername);
    passwordView = findViewById(R.id.authPassword);
    password2View = findViewById(R.id.authPassword2);
    codeView = findViewById(R.id.authCode);
    statusView = findViewById(R.id.authStatus);
    submitView = findViewById(R.id.authSubmit);
    getCodeView = findViewById(R.id.authGetCode);

    usernameView.setFilters(new InputFilter[] { new InputFilter.LengthFilter(32) });
    String lastUsername = AuthManager.lastUsername(this);
    if (lastUsername != null) {
      usernameView.setText(lastUsername);
    }

    submitView.setOnClickListener(this);
    getCodeView.setOnClickListener(this);

    AuthManager.probe(this);
  }

  private String value (EditText view) {
    return view.getText() != null ? view.getText().toString().trim() : "";
  }

  private void setBusy (boolean busy) {
    submitView.setEnabled(!busy);
    getCodeView.setEnabled(!busy);
    submitView.setText(busy ? R.string.auth_wait : R.string.auth_btn_continue);
  }

  private boolean validateAccountFields () {
    String username = value(usernameView).toLowerCase();
    String password = value(passwordView);
    if (username.isEmpty() || password.isEmpty()) {
      statusView.setText(R.string.auth_err_empty_fields);
      return false;
    }
    if (!username.matches("^[a-z0-9_]{3,32}$")) {
      statusView.setText(R.string.auth_err_bad_username);
      return false;
    }
    if (password.length() < 4) {
      statusView.setText(R.string.auth_err_short_password);
      return false;
    }
    return true;
  }

  private void requestCode () {
    if (!validateAccountFields()) {
      return;
    }
    setBusy(true);
    statusView.setText(R.string.auth_wait);
    final String username = value(usernameView).toLowerCase();
    final String password = value(passwordView);
    final String password2 = value(password2View);
    AuthManager.requestCode(this, username, password, password2, (code, error) -> {
      setBusy(false);
      if (error != null) {
        statusView.setText(errorText(error));
        return;
      }
      codeView.setText(code);
      statusView.setText(getString(R.string.auth_code_sent, code));
      ConnectionLog.add("Firebase: \u043a\u043e\u0434 \u0434\u043b\u044f %s \u2014 %s", username, code);
    });
  }

  private void submit () {
    if (!validateAccountFields()) {
      return;
    }
    String code = value(codeView);
    if (code.isEmpty()) {
      statusView.setText(R.string.auth_err_code_first);
      return;
    }
    setBusy(true);
    statusView.setText(R.string.auth_wait);
    AuthManager.loginWithCode(this, value(usernameView).toLowerCase(), value(passwordView),
      value(password2View), code, error -> {
        setBusy(false);
        if (error != null) {
          statusView.setText(errorText(error));
          return;
        }
        statusView.setText(null);
        openDialogs();
      });
  }

  private int errorText (String error) {
    switch (error) {
      case "wrongCode":
        return R.string.auth_err_wrong_code;
      case "wrongPassword2":
        return R.string.auth_err_wrong_password2;
      case "wrongPassword":
      case "wrongPass":
        return R.string.auth_err_wrong_pass;
      case "noUser":
        return R.string.auth_err_no_user;
      case "taken":
        return R.string.auth_err_taken;
      default:
        return R.string.auth_err_network;
    }
  }

  private void openDialogs () {
    UI.showToast("\u0414\u043e\u0431\u0440\u043e \u043f\u043e\u0436\u0430\u043b\u043e\u0432\u0430\u0442\u044c", 0);
    Intent intent = new Intent(this, DialogsActivity.class);
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    startActivity(intent);
    finish();
  }

  @Override
  public void onClick (View v) {
    int id = v.getId();
    if (id == R.id.authSubmit) {
      submit();
    } else if (id == R.id.authGetCode) {
      requestCode();
    }
  }
}
