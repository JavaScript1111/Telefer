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
import android.view.View;
import android.widget.TextView;

import org.thunderdog.challegram.R;

/**
 * Bottom navigation shared by the chats list, settings and profile screens.
 * Every tab is a whole-button white ripple (see drawable/ripple_wide.xml).
 */
final class Tabs {
  private Tabs () { }

  static void setup (final Activity activity, final int activeTab) {
    View chats = activity.findViewById(R.id.tabChats);
    View contacts = activity.findViewById(R.id.tabContacts);
    View settings = activity.findViewById(R.id.tabSettings);
    View profile = activity.findViewById(R.id.tabProfile);
    if (chats == null || contacts == null || settings == null || profile == null) {
      return;
    }

    if (chats != null) {
      chats.setOnClickListener(v -> activity.startActivity(new Intent(activity, DialogsActivity.class)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)));
    }
    contacts.setOnClickListener(v -> activity.startActivity(new Intent(activity, SearchActivity.class)));
    settings.setOnClickListener(v -> activity.startActivity(new Intent(activity, SettingsActivity.class)
      .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)));
    profile.setOnClickListener(v -> activity.startActivity(new Intent(activity, ProfileActivity.class)
      .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)));

    highlight(activity, R.id.tabChatsLabel, R.id.tabChats, activeTab == 0);
    highlight(activity, R.id.tabContactsLabel, R.id.tabContacts, activeTab == 1);
    highlight(activity, R.id.tabSettingsLabel, R.id.tabSettings, activeTab == 2);
    highlight(activity, R.id.tabProfileLabel, R.id.tabProfile, activeTab == 3);

    TextView profileIcon = activity.findViewById(R.id.tabProfileIcon);
    if (profileIcon != null) {
      String name = AuthManager.displayName(activity);
      if (name == null || name.isEmpty()) {
        name = AuthManager.username(activity);
      }
      profileIcon.setText(name == null || name.isEmpty()
        ? "?"
        : String.valueOf(Character.toUpperCase(name.charAt(0))));
    }
  }

  private static void highlight (Activity activity, int labelId, int containerId, boolean active) {
    TextView label = activity.findViewById(labelId);
    if (label != null) {
      label.setTextColor(active ? 0xFF57B158 : 0xFFF2F2F2);
    }
    View container = activity.findViewById(containerId);
    if (container != null) {
      container.setBackgroundResource(active ? R.drawable.pill_active : R.drawable.ripple_wide);
    }
    View icon = null;
    switch (containerId) {
      case R.id.tabChats:
        icon = container instanceof android.view.ViewGroup
          ? ((android.view.ViewGroup) container).getChildAt(0) : null;
        break;
      case R.id.tabContacts:
        icon = container instanceof android.view.ViewGroup
          ? ((android.view.ViewGroup) container).getChildAt(0) : null;
        break;
      case R.id.tabSettings:
        icon = activity.findViewById(R.id.tabSettingsIcon);
        break;
    }
    if (icon instanceof android.widget.ImageView) {
      ((android.widget.ImageView) icon).setColorFilter(active ? 0xFF57B158 : 0xFFF2F2F2);
    }
  }
}
