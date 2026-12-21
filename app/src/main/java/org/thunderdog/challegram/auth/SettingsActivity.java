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
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import org.thunderdog.challegram.R;

/**
 * Settings screen: the account switch card plus the Telegram-style menu rows.
 * Every row is fully clickable with a white ripple across the whole button.
 */
public class SettingsActivity extends Activity {
  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (!AuthManager.isLoggedIn(this)) {
      startActivity(new Intent(this, AuthActivity.class).putExtra("form", true));
      finish();
      return;
    }
    setContentView(R.layout.activity_settings);

    String name = AuthManager.displayName(this);
    String username = AuthManager.username(this);
    if (name == null || name.isEmpty()) {
      name = username;
    }
    String initial = name == null || name.isEmpty()
      ? "?"
      : String.valueOf(Character.toUpperCase(name.charAt(0)));

    setInitial(R.id.settingsAvatar, initial);
    setInitial(R.id.accountsAvatar, initial);
    ((TextView) findViewById(R.id.settingsName)).setText(name == null ? "" : name);
    ((TextView) findViewById(R.id.settingsSub)).setText(
      username == null || username.isEmpty() ? getString(R.string.account_server) : "@" + username
    );
    ((TextView) findViewById(R.id.accountsName)).setText(name == null ? "" : name);
    ((TextView) findViewById(R.id.accountsBadge)).setText("1");

    Tabs.setup(this, 2);

    click(R.id.settingsQr, R.string.settings_qr);
    click(R.id.settingsSearch, R.string.search_title_hint);
    click(R.id.settingsMore, -1, () -> {
      startActivity(new Intent(this, NativeRenderActivity.class));
    });
    click(R.id.settingsCamera, R.string.profile_photo);
    click(R.id.rowAccounts, -1, () -> {
      startActivity(new Intent(this, AccountActivity.class));
    });
    click(R.id.rowAccount, -1, () -> {
      startActivity(new Intent(this, AccountActivity.class));
    });
    click(R.id.rowChatSettings, R.string.account_chat_appearance);
    click(R.id.rowPrivacy, R.string.account_privacy);
    click(R.id.rowNotifications, R.string.account_notifications);
    click(R.id.rowData, R.string.account_data);
    click(R.id.rowFolders, R.string.account_folders);
    click(R.id.rowDevices, R.string.account_devices);
    click(R.id.rowBattery, R.string.account_battery);
  }

  private void setInitial (int id, String initial) {
    View view = findViewById(id);
    if (view instanceof TextView) {
      ((TextView) view).setText(initial);
    }
  }

  private void click (int id, int labelRes) {
    click(id, labelRes, null);
  }

  private void click (final int id, final int labelRes, final Runnable action) {
    View view = findViewById(id);
    if (view == null) {
      return;
    }
    view.setOnClickListener(v -> {
      if (action != null) {
        action.run();
      } else if (labelRes != 0) {
        Toast.makeText(this, labelRes, Toast.LENGTH_SHORT).show();
      }
    });
  }
}
