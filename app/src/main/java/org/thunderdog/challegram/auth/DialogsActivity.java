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
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.thunderdog.challegram.R;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * List of the user's conversations, stored in /userDialogs/&lt;username&gt;
 * of the project's Firebase Realtime Database.
 */
public class DialogsActivity extends Activity {
  private static final long POLL_INTERVAL_MS = 3_000;

  private static final int[] AVATAR_COLORS = {
    0xFF2B5278, 0xFF3E6B4F, 0xFF6B4F9E, 0xFF9E6B4F, 0xFF4F7C9E, 0xFF8E4F6B
  };

  private final Handler handler = new Handler(Looper.getMainLooper());
  private boolean polling;
  private boolean loading;

  private RecyclerView list;
  private TextView emptyView;
  private DialogAdapter adapter;

  private final Runnable pollRunnable = new Runnable () {
    @Override
    public void run () {
      refresh();
      if (polling) {
        handler.postDelayed(this, POLL_INTERVAL_MS);
      }
    }
  };

  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (!AuthManager.isLoggedIn(this)) {
      startActivity(new Intent(this, AuthActivity.class).putExtra("form", true));
      finish();
      return;
    }
    setContentView(R.layout.activity_dialogs);

    list = findViewById(R.id.dialogList);
    emptyView = findViewById(R.id.dialogEmpty);
    View searchView = findViewById(R.id.dialogSearch);
    View avatarView = findViewById(R.id.dialogHeaderAvatar);
    TextView initialView = findViewById(R.id.dialogHeaderAvatarInitial);
    TextView headerTitle = findViewById(R.id.dialogHeaderTitle);

    searchView.setOnClickListener(v -> startActivity(new Intent(this, SearchActivity.class)));
    // The account avatar opens the account screen (our servers).
    avatarView.setOnClickListener(v -> startActivity(new Intent(this, AccountActivity.class)));
    findViewById(R.id.dialogHeaderMore).setOnClickListener(v -> startActivity(new Intent(this, AccountActivity.class)));
    findViewById(R.id.dialogFab).setOnClickListener(v -> startActivity(new Intent(this, SearchActivity.class)));
    findViewById(R.id.tabContacts).setOnClickListener(v -> startActivity(new Intent(this, SearchActivity.class)));
    findViewById(R.id.tabSettings).setOnClickListener(v -> startActivity(new Intent(this, AccountActivity.class)));
    findViewById(R.id.tabProfile).setOnClickListener(v -> startActivity(new Intent(this, AccountActivity.class)));
    String name = AuthManager.displayName(this);
    if (name == null || name.isEmpty()) {
      name = AuthManager.username(this);
    }
    if (name != null && !name.isEmpty()) {
      initialView.setText(String.valueOf(Character.toUpperCase(name.charAt(0))));
      if (headerTitle != null) {
        headerTitle.setText(getString(R.string.AppName) + "  \u00b7  \u043d\u0430\u0448\u0438 \u0441\u0435\u0440\u0432\u0435\u0440\u044b \u043e\u043a");
      }
    }
    GradientDrawable avatarBackground = new GradientDrawable();
    avatarBackground.setShape(GradientDrawable.OVAL);
    avatarBackground.setColor(0xFF2B5278);
    findViewById(R.id.dialogHeaderAvatarBg).setBackground(avatarBackground);

    adapter = new DialogAdapter();
    list.setLayoutManager(new LinearLayoutManager(this));
    list.setAdapter(adapter);
  }

  @Override
  protected void onResume () {
    super.onResume();
    polling = true;
    handler.post(pollRunnable);
  }

  @Override
  protected void onPause () {
    polling = false;
    handler.removeCallbacks(pollRunnable);
    super.onPause();
  }

  private void refresh () {
    if (loading) {
      return;
    }
    loading = true;
    AuthManager.fetchDialogs(this, (dialogs, error) -> {
      loading = false;
      if (isFinishing() || isDestroyed() || dialogs == null) {
        return;
      }
      adapter.setDialogs(dialogs);
      emptyView.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
    });
  }

  // Adapter

  private class DialogAdapter extends RecyclerView.Adapter<DialogAdapter.Holder> {
    private final List<AuthManager.Dialog> items = new ArrayList<>();
    private String signature = "";

    void setDialogs (List<AuthManager.Dialog> dialogs) {
      String newSignature = dialogs.size() + ":" + (dialogs.isEmpty() ? "" : dialogs.get(0).id + dialogs.get(dialogs.size() - 1).time);
      if (!signature.equals(newSignature)) {
        signature = newSignature;
        items.clear();
        items.addAll(dialogs);
        notifyDataSetChanged();
      }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder (@NonNull ViewGroup parent, int viewType) {
      View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_dialog, parent, false);
      return new Holder(view);
    }

    @Override
    public void onBindViewHolder (@NonNull Holder holder, int position) {
      AuthManager.Dialog dialog = items.get(position);
      String title = dialog.title != null && !dialog.title.isEmpty() ? dialog.title : "@" + dialog.peer;
      holder.title.setText(title);
      holder.subtitle.setText(dialog.lastMessage != null ? dialog.lastMessage : "");
      holder.time.setText(dialog.time > 0 ? TIME_FORMAT.format(new Date(dialog.time)) : "");

      GradientDrawable background = new GradientDrawable();
      background.setShape(GradientDrawable.OVAL);
      background.setColor(AVATAR_COLORS[(dialog.peer.hashCode() % AVATAR_COLORS.length + AVATAR_COLORS.length) % AVATAR_COLORS.length]);
      holder.avatar.setBackground(background);
      holder.initial.setText(title.isEmpty() ? "?" : String.valueOf(Character.toUpperCase(title.charAt(0))));

      holder.itemView.setOnClickListener(v ->
        ChatActivity.open(DialogsActivity.this, dialog.id, title, dialog.peer));
    }

    @Override
    public int getItemCount () {
      return items.size();
    }

    class Holder extends RecyclerView.ViewHolder {
      final View avatar;
      final TextView initial;
      final TextView title;
      final TextView subtitle;
      final TextView time;

      Holder (@NonNull View itemView) {
        super(itemView);
        avatar = itemView.findViewById(R.id.itemAvatar);
        initial = itemView.findViewById(R.id.itemInitial);
        title = itemView.findViewById(R.id.itemTitle);
        subtitle = itemView.findViewById(R.id.itemSubtitle);
        time = itemView.findViewById(R.id.itemTime);
      }
    }
  }

  private static final SimpleDateFormat TIME_FORMAT = new SimpleDateFormat("HH:mm", Locale.getDefault());
}
