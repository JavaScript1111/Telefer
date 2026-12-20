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
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.thunderdog.challegram.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Finds registered users by name or @username and opens a private dialog.
 */
public class SearchActivity extends Activity {
  private static final int[] AVATAR_COLORS = {
    0xFF2B5278, 0xFF3E6B4F, 0xFF6B4F9E, 0xFF9E6B4F, 0xFF4F7C9E, 0xFF8E4F6B
  };

  private final List<AuthManager.User> all = new ArrayList<>();
  private final List<AuthManager.User> shown = new ArrayList<>();

  private EditText input;
  private RecyclerView list;
  private TextView emptyView;
  private UserAdapter adapter;

  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    if (!AuthManager.isLoggedIn(this)) {
      startActivity(new Intent(this, AuthActivity.class).putExtra("form", true));
      finish();
      return;
    }
    setContentView(R.layout.activity_search);

    TextView backView = findViewById(R.id.searchBack);
    input = findViewById(R.id.searchInput);
    list = findViewById(R.id.searchList);
    emptyView = findViewById(R.id.searchEmpty);

    backView.setOnClickListener(v -> finish());

    adapter = new UserAdapter();
    list.setLayoutManager(new LinearLayoutManager(this));
    list.setAdapter(adapter);

    input.addTextChangedListener(new TextWatcher () {
      @Override
      public void beforeTextChanged (CharSequence s, int start, int count, int after) { }

      @Override
      public void onTextChanged (CharSequence s, int start, int before, int count) { }

      @Override
      public void afterTextChanged (Editable s) {
        applyFilter();
      }
    });

    AuthManager.fetchUsers((users, error) -> {
      if (isFinishing() || isDestroyed()) {
        return;
      }
      if (users == null) {
        Toast.makeText(this, R.string.auth_err_network, Toast.LENGTH_SHORT).show();
        return;
      }
      String self = AuthManager.username(this);
      all.clear();
      for (AuthManager.User user : users) {
        if (self == null || !self.equals(user.username)) {
          all.add(user);
        }
      }
      applyFilter();
    });
  }

  private void applyFilter () {
    String query = input.getText().toString().trim().toLowerCase(Locale.ROOT);
    if (query.startsWith("@")) {
      query = query.substring(1);
    }
    shown.clear();
    for (AuthManager.User user : all) {
      String name = user.name != null ? user.name.toLowerCase(Locale.ROOT) : "";
      if (query.isEmpty() || name.contains(query) || user.username.contains(query)) {
        shown.add(user);
      }
    }
    adapter.notifyDataSetChanged();
    emptyView.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
  }

  private void openChat (AuthManager.User user) {
    String me = AuthManager.username(this);
    if (me == null) {
      return;
    }
    String title = user.name != null && !user.name.isEmpty() ? user.name : "@" + user.username;
    String dialogId = AuthManager.privateDialogId(me, user.username);
    AuthManager.ensureDialogAsync(this, dialogId, user.username, title);
    ChatActivity.open(this, dialogId, title, user.username);
  }

  // Adapter

  private class UserAdapter extends RecyclerView.Adapter<UserAdapter.Holder> {
    @NonNull
    @Override
    public Holder onCreateViewHolder (@NonNull ViewGroup parent, int viewType) {
      View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_dialog, parent, false);
      return new Holder(view);
    }

    @Override
    public void onBindViewHolder (@NonNull Holder holder, int position) {
      AuthManager.User user = shown.get(position);
      String title = user.name != null && !user.name.isEmpty() ? user.name : "@" + user.username;
      holder.title.setText(title);
      holder.subtitle.setText("@" + user.username);
      holder.time.setVisibility(View.GONE);

      GradientDrawable background = new GradientDrawable();
      background.setShape(GradientDrawable.OVAL);
      background.setColor(AVATAR_COLORS[(user.username.hashCode() % AVATAR_COLORS.length + AVATAR_COLORS.length) % AVATAR_COLORS.length]);
      holder.avatar.setBackground(background);
      holder.initial.setText(title.isEmpty() ? "?" : String.valueOf(Character.toUpperCase(title.charAt(0))));

      holder.itemView.setOnClickListener(v -> openChat(user));
    }

    @Override
    public int getItemCount () {
      return shown.size();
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
}
