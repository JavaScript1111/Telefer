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

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/**
 * A SurfaceView whose content is drawn entirely by the native Vulkan renderer
 * (app/jni/telefer_vulkan.c). Java owns nothing but the window and the tick.
 */
public class VulkanSurfaceView extends SurfaceView implements SurfaceHolder.Callback {
  public interface Listener {
    void onVulkanReady (String description);
    void onVulkanFailed (String reason);
  }

  private static final boolean LIBRARY_LOADED;

  static {
    boolean loaded;
    try {
      System.loadLibrary("telefervulkan");
      loaded = true;
    } catch (Throwable t) {
      loaded = false;
    }
    LIBRARY_LOADED = loaded;
  }

  public static boolean isSupported () {
    return LIBRARY_LOADED && Build.VERSION.SDK_INT >= 24;
  }

  public static String probe () {
    if (!LIBRARY_LOADED) {
      return "telefervulkan.so не загрузилась";
    }
    try {
      String result = nativeProbe();
      return result != null ? result : "Vulkan не ответил";
    } catch (Throwable t) {
      return String.valueOf(t.getMessage());
    }
  }

  private long handle;
  private Thread thread;
  private volatile boolean running;
  private Listener listener;

  public VulkanSurfaceView (Context context) {
    super(context);
    init();
  }

  public VulkanSurfaceView (Context context, AttributeSet attrs) {
    super(context, attrs);
    init();
  }

  private void init () {
    getHolder().addCallback(this);
  }

  public void setListener (Listener listener) {
    this.listener = listener;
  }

  @Override
  public boolean onTouchEvent (android.view.MotionEvent event) {
    if (handle == 0) {
      return super.onTouchEvent(event);
    }
    int action;
    switch (event.getActionMasked()) {
      case android.view.MotionEvent.ACTION_DOWN:
        action = 0;
        break;
      case android.view.MotionEvent.ACTION_MOVE:
        action = 1;
        break;
      default:
        action = 2;
        break;
    }
    // Only coordinates and the action travel to C: the ripple itself is native.
    nativeTouch(handle, event.getX(), event.getY(), action);
    return true;
  }

  @Override
  public void surfaceCreated (SurfaceHolder holder) {
    if (!isSupported()) {
      notifyFailed("Vulkan недоступен (нужен Android 7.0+)");
      return;
    }
    Surface surface = holder.getSurface();
    handle = nativeCreate(surface);
    if (handle == 0) {
      notifyFailed(nativeLastError() != null ? nativeLastError() : "nativeCreate failed");
      return;
    }
    String description = nativeDescribe(handle);
    notifyReady(description != null ? description : "Vulkan OK");
    running = true;
    thread = new Thread(() -> {
      float pulse;
      while (running) {
        pulse = (float) (0.5 + 0.5 * Math.sin(System.nanoTime() / 1_000_000_000.0));
        int result = nativeRenderFrame(handle, pulse);
        if (result < 0) {
          break;
        }
        try {
          Thread.sleep(16L);
        } catch (InterruptedException e) {
          break;
        }
      }
    }, "TeleferVulkan");
    thread.start();
  }

  @Override
  public void surfaceChanged (SurfaceHolder holder, int format, int width, int height) {
    // the renderer recreates its swapchain itself
  }

  @Override
  public void surfaceDestroyed (SurfaceHolder holder) {
    running = false;
    if (thread != null) {
      try {
        thread.join(500L);
      } catch (InterruptedException ignored) { }
      thread = null;
    }
    if (handle != 0) {
      nativeDestroy(handle);
      handle = 0;
    }
  }

  private void notifyReady (String description) {
    if (listener != null) {
      post(() -> listener.onVulkanReady(description));
    }
  }

  private void notifyFailed (String reason) {
    if (listener != null) {
      post(() -> listener.onVulkanFailed(reason));
    }
  }

  private static native String nativeProbe ();
  private static native long nativeCreate (Surface surface);
  private static native String nativeDescribe (long handle);
  private static native String nativeLastError ();
  private static native int nativeRenderFrame (long handle, float pulse);
  private static native void nativeTouch (long handle, float x, float y, int action);
  private static native void nativeDestroy (long handle);
}
