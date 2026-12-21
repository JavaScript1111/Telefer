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
import android.view.View;
import android.widget.Toast;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.widget.TextView;

import org.thunderdog.challegram.R;

/**
 * The user's own account: identity comes from the Firebase Realtime
 * Database registration (name + @username), not from Telegram.
 */
public class AccountActivity extends Activity {
  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (!AuthManager.isLoggedIn(this)) {
      startActivity(new Intent(this, AuthActivity.class).putExtra("form", true));
      finish();
      return;
    }
    setContentView(R.layout.activity_account);

    View backView = findViewById(R.id.accountBack);
    TextView initialView = findViewById(R.id.accountInitial);
    TextView nameView = findViewById(R.id.accountName);
    TextView usernameView = findViewById(R.id.accountUsername);
    TextView serverView = findViewById(R.id.accountServer);
    View logoutView = findViewById(R.id.accountLogout);

    backView.setOnClickListener(v -> finish());

    String name = AuthManager.displayName(this);
    String username = AuthManager.username(this);
    if (name == null || name.isEmpty()) {
      name = username != null ? username : "";
    }

    GradientDrawable background = new GradientDrawable();
    background.setShape(GradientDrawable.OVAL);
    background.setColor(0xFF2B5278);
    findViewById(R.id.accountAvatar).setBackground(background);
    initialView.setText(name.isEmpty() ? "?" : String.valueOf(Character.toUpperCase(name.charAt(0))));
    nameView.setText(name);
    usernameView.setText(username != null ? "@" + username : "");
    serverView.setText(R.string.account_server);

    Tabs.setup(this, 3);

    findViewById(R.id.accountCamera).setOnClickListener(v ->
      Toast.makeText(this, R.string.profile_photo, Toast.LENGTH_SHORT).show());
    findViewById(R.id.accountRowPhoto).setOnClickListener(v ->
      Toast.makeText(this, R.string.profile_photo, Toast.LENGTH_SHORT).show());
    findViewById(R.id.accountRowEdit).setOnClickListener(v ->
      Toast.makeText(this, R.string.account_edit, Toast.LENGTH_SHORT).show());
    findViewById(R.id.accountMore).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));

    logoutView.setOnClickListener(v -> {
      AuthManager.logout(this);
      startActivity(new Intent(this, AuthActivity.class).putExtra("form", true));
      finish();
    });
  }
}
