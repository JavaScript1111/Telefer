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
 * Own profile: avatar, action buttons, channel card and the info card,
 * mirroring the Telegram profile screen.
 */
public class ProfileActivity extends Activity {
  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (!AuthManager.isLoggedIn(this)) {
      startActivity(new Intent(this, AuthActivity.class).putExtra("form", true));
      finish();
      return;
    }
    setContentView(R.layout.activity_profile);

    String name = AuthManager.displayName(this);
    String username = AuthManager.username(this);
    if (name == null || name.isEmpty()) {
      name = username;
    }
    String initial = name == null || name.isEmpty()
      ? "?"
      : String.valueOf(Character.toUpperCase(name.charAt(0)));

    setText(R.id.profileAvatar, initial);
    setText(R.id.profileChannelInitial, initial);
    setText(R.id.profileName, name == null ? "" : name);
    setText(R.id.profileChannelName, name == null ? "" : name);
    setText(R.id.profileChannelSubs, getString(R.string.profile_subscribers, 1));
    setText(R.id.profileChannelLink, username == null || username.isEmpty() ? "" : "@" + username);

    Tabs.setup(this, 3);

    click(R.id.profileQr, R.string.settings_qr);
    click(R.id.profileMore, R.string.settings_more);
    click(R.id.profileCamera, R.string.profile_photo);
    click(R.id.profilePhoto, R.string.profile_photo);
    click(R.id.profileEdit, R.string.account_edit);
    click(R.id.profileSettings, -1, () -> startActivity(new Intent(this, SettingsActivity.class)));
    click(R.id.profileTabPosts, -1, () -> setTextColor(R.id.profileTabPosts, 0xFF57B158));
    click(R.id.profileTabArchive, -1, () -> {
      setTextColor(R.id.profileTabPosts, 0xFF8E8E93);
      setTextColor(R.id.profileTabArchive, 0xFF57B158);
    });
    click(R.id.profileTabGifts, -1, () -> {
      setTextColor(R.id.profileTabPosts, 0xFF8E8E93);
      setTextColor(R.id.profileTabArchive, 0xFF8E8E93);
      setTextColor(R.id.profileTabGifts, 0xFF57B158);
    });
  }

  private void setText (int id, String text) {
    View view = findViewById(id);
    if (view instanceof TextView) {
      ((TextView) view).setText(text);
    }
  }

  private void setTextColor (int id, int color) {
    View view = findViewById(id);
    if (view instanceof TextView) {
      ((TextView) view).setTextColor(color);
    }
  }

  private void click (final int id, final int labelRes) {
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
