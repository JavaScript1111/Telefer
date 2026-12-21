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
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import org.thunderdog.challegram.R;

/**
 * Checks that the native Vulkan renderer really works on this device:
 * the picture is produced by app/jni/telefer_vulkan.c, not by Android views.
 */
public class NativeRenderActivity extends Activity implements VulkanSurfaceView.Listener {
  private TextView status;

  @Override
  protected void onCreate (Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    setContentView(R.layout.activity_native_render);

    status = findViewById(R.id.nativeStatus);
    View close = findViewById(R.id.nativeClose);
    close.setOnClickListener(v -> finish());

    VulkanSurfaceView view = findViewById(R.id.nativeSurface);
    view.setListener(this);

    status.setText(VulkanSurfaceView.isSupported()
      ? "Vulkan: " + VulkanSurfaceView.probe() + "\nНажми кнопку — волна рисуется нативно"
      : "Vulkan: недоступен на этом устройстве\n" + VulkanSurfaceView.probe());
  }

  @Override
  public void onVulkanReady (String description) {
    status.setText("Vulkan: OK · " + description);
  }

  @Override
  public void onVulkanFailed (String reason) {
    status.setText("Vulkan: ошибка · " + reason);
  }
}
