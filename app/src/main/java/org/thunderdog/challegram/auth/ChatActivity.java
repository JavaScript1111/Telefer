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
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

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
 * A private conversation stored in the project's Firebase Realtime Database
 * under /messages/&lt;dialogId&gt;. Messages are refreshed by polling.
 */
public class ChatActivity extends Activity {
  private static final long POLL_INTERVAL_MS = 2_000;

  private static final String EXTRA_DIALOG_ID = "dialogId";
  private static final String EXTRA_TITLE = "title";
  private static final String EXTRA_PEER = "peer";

  public static void open (Activity activity, String dialogId, String title, String peer) {
    Intent intent = new Intent(activity, ChatActivity.class);
    intent.putExtra(EXTRA_DIALOG_ID, dialogId);
    intent.putExtra(EXTRA_TITLE, title);
    intent.putExtra(EXTRA_PEER, peer);
    activity.startActivity(intent);
  }

  private final Handler handler = new Handler(Looper.getMainLooper());
  private boolean polling;
  private boolean loading;
  private boolean sending;

  private String dialogId;
  private String peerUsername;
  private String peerTitle;

  private RecyclerView list;
  private TextView emptyView;
  private EditText input;
  private MessageAdapter adapter;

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
    dialogId = getIntent().getStringExtra(EXTRA_DIALOG_ID);
    peerUsername = getIntent().getStringExtra(EXTRA_PEER);
    peerTitle = getIntent().getStringExtra(EXTRA_TITLE);
    if (TextUtils.isEmpty(dialogId)) {
      startActivity(new Intent(this, DialogsActivity.class));
      finish();
      return;
    }
    if (TextUtils.isEmpty(peerTitle)) {
      peerTitle = !TextUtils.isEmpty(peerUsername) ? "@" + peerUsername : dialogId;
    }

    setContentView(R.layout.activity_chat);

    list = findViewById(R.id.chatList);
    emptyView = findViewById(R.id.chatEmpty);
    input = findViewById(R.id.chatInput);
    TextView titleView = findViewById(R.id.chatPeerTitle);
    TextView backView = findViewById(R.id.chatBack);
    TextView sendView = findViewById(R.id.chatSend);

    titleView.setText(peerTitle);
    backView.setOnClickListener(v -> finish());
    sendView.setOnClickListener(v -> send());

    adapter = new MessageAdapter();
    list.setLayoutManager(new LinearLayoutManager(this));
    list.setAdapter(adapter);

    input.setOnEditorActionListener((v, actionId, event) -> {
      if (actionId == EditorInfo.IME_ACTION_SEND) {
        send();
        return true;
      }
      return false;
    });

    if (!TextUtils.isEmpty(peerUsername)) {
      AuthManager.ensureDialogAsync(this, dialogId, peerUsername, peerTitle);
    }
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
    AuthManager.fetchMessages(dialogId, (messages, error) -> {
      loading = false;
      if (isFinishing() || isDestroyed() || messages == null) {
        return;
      }
      boolean grew = adapter.setMessages(messages);
      emptyView.setVisibility(adapter.getItemCount() == 0 ? View.VISIBLE : View.GONE);
      if (grew) {
        list.scrollToPosition(adapter.getItemCount() - 1);
      }
    });
  }

  private void send () {
    String text = input.getText().toString().trim();
    if (TextUtils.isEmpty(text) || sending) {
      return;
    }
    sending = true;
    AuthManager.sendMessage(this, dialogId, peerUsername, peerTitle, text, error -> {
      sending = false;
      if (isFinishing() || isDestroyed()) {
        return;
      }
      if (error != null) {
        Toast.makeText(this, R.string.chat_err_send, Toast.LENGTH_SHORT).show();
        return;
      }
      input.setText("");
      refresh();
    });
  }

  // Adapter

  private class MessageAdapter extends RecyclerView.Adapter<MessageAdapter.Holder> {
    private final List<AuthManager.Message> items = new ArrayList<>();
    private String signature = "";
    private String selfUsername;

    boolean setMessages (List<AuthManager.Message> messages) {
      String newSignature = messages.size() + ":" + (messages.isEmpty() ? "" : messages.get(messages.size() - 1).id);
      boolean changed = !signature.equals(newSignature);
      if (changed) {
        boolean grew = messages.size() > items.size();
        signature = newSignature;
        items.clear();
        items.addAll(messages);
        notifyDataSetChanged();
        return grew;
      }
      return false;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder (@NonNull ViewGroup parent, int viewType) {
      View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_message, parent, false);
      return new Holder(view);
    }

    @Override
    public void onBindViewHolder (@NonNull Holder holder, int position) {
      AuthManager.Message message = items.get(position);
      if (selfUsername == null) {
        selfUsername = AuthManager.username(ChatActivity.this);
      }
      boolean own = message.username != null && message.username.equals(selfUsername);
      holder.bubble.setBackgroundResource(own ? R.drawable.msg_bubble_own : R.drawable.msg_bubble_other);
      ViewGroup.LayoutParams lp = holder.bubble.getLayoutParams();
      if (lp instanceof android.widget.LinearLayout.LayoutParams) {
        ((android.widget.LinearLayout.LayoutParams) lp).gravity = own ? android.view.Gravity.END : android.view.Gravity.START;
        holder.bubble.setLayoutParams(lp);
      }
      if (own) {
        holder.name.setVisibility(View.GONE);
      } else {
        holder.name.setVisibility(View.VISIBLE);
        String display = message.name != null && !message.name.isEmpty() ? message.name : "@" + message.username;
        holder.name.setText(display);
      }
      holder.text.setText(message.text);
      holder.time.setText(message.time > 0 ? TIME_FORMAT.format(new Date(message.time)) : "");
    }

    @Override
    public int getItemCount () {
      return items.size();
    }

    class Holder extends RecyclerView.ViewHolder {
      final View bubble;
      final TextView name;
      final TextView text;
      final TextView time;

      Holder (@NonNull View itemView) {
        super(itemView);
        bubble = itemView.findViewById(R.id.msgBubble);
        name = itemView.findViewById(R.id.msgName);
        text = itemView.findViewById(R.id.msgText);
        time = itemView.findViewById(R.id.msgTime);
      }
    }
  }

  private static final SimpleDateFormat TIME_FORMAT = new SimpleDateFormat("HH:mm", Locale.getDefault());
}
