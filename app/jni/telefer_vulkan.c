/*
 * This file is a part of Telefer
 *
 * Native (C) Vulkan renderer: creates its own instance, Android surface,
 * swapchain and presents frames without a single Android view involved.
 * Java only hands over the ANativeWindow and ticks the frame loop.
 *
 * The Vulkan loader is opened with dlopen(), so the library also loads on
 * devices without Vulkan (API < 24) and simply reports "not available".
 */
#include <jni.h>
#include <android/log.h>
#include <android/native_window_jni.h>

#define VK_USE_PLATFORM_ANDROID_KHR 1
#include <vulkan/vulkan.h>

#include "telefer_shaders.h"

#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define TAG "TeleferVulkan"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

typedef struct {
  PFN_vkGetInstanceProcAddr GetInstanceProcAddr;
  PFN_vkGetDeviceProcAddr GetDeviceProcAddr;
} Loader;

typedef struct {
  VkInstance instance;
  VkPhysicalDevice physical;
  VkDevice device;
  VkQueue queue;
  uint32_t queueFamily;
  VkSurfaceKHR surface;
  ANativeWindow *window;

  VkSwapchainKHR swapchain;
  VkFormat format;
  VkColorSpaceKHR colorSpace;
  VkExtent2D extent;
  uint32_t imageCount;
  VkImage *images;
  VkImageView *views;
  VkFramebuffer *framebuffers;

  VkRenderPass renderPass;
  VkCommandPool commandPool;
  VkCommandBuffer commandBuffer;
  VkSemaphore imageAvailable;
  VkSemaphore renderFinished;
  VkFence fence;

  VkPipeline pipeline;
  VkPipelineLayout pipelineLayout;
  VkShaderModule vertexModule;
  VkShaderModule fragmentModule;
  VkBuffer vertexBuffer;
  VkDeviceMemory vertexMemory;
  VkExtent2D viewportExtent;

  /* ripple state, animated on the GPU */
  float rippleX;
  float rippleY;
  int rippleActive;
  int64_t rippleStartNs;

  char deviceName[256];
  char lastError[256];
  uint32_t apiVersion;
} Renderer;

/* Must stay in sync with PUSH in tools/gen-vulkan-shaders.py */
typedef struct {
  float center[2];
  float half[2];
  float rippleCenter[2];
  float radius;
  float rippleRadius;
  float rippleAlpha;
  float pad;
  float pad2[2];
  float bg[4];
  float button[4];
} PushConstants;

static Loader loader;
static void *loaderHandle;
static int loaderReady;
static Renderer *active;

/* ---- instance level function pointers ---- */
static PFN_vkCreateAndroidSurfaceKHR pCreateAndroidSurfaceKHR;
static PFN_vkDestroySurfaceKHR pDestroySurfaceKHR;
static PFN_vkEnumeratePhysicalDevices pEnumeratePhysicalDevices;
static PFN_vkGetPhysicalDeviceProperties pGetPhysicalDeviceProperties;
static PFN_vkGetPhysicalDeviceMemoryProperties pGetPhysicalDeviceMemoryProperties;
static PFN_vkGetPhysicalDeviceQueueFamilyProperties pGetPhysicalDeviceQueueFamilyProperties;
static PFN_vkGetPhysicalDeviceSurfaceSupportKHR pGetPhysicalDeviceSurfaceSupportKHR;
static PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR pGetPhysicalDeviceSurfaceCapabilitiesKHR;
static PFN_vkGetPhysicalDeviceSurfaceFormatsKHR pGetPhysicalDeviceSurfaceFormatsKHR;
static PFN_vkCreateDevice pCreateDevice;
static PFN_vkDestroyInstance pDestroyInstance;
static PFN_vkGetDeviceProcAddr pGetDeviceProcAddr;

/* ---- device level function pointers ---- */
static PFN_vkGetDeviceQueue pGetDeviceQueue;
static PFN_vkCreateSwapchainKHR pCreateSwapchainKHR;
static PFN_vkDestroySwapchainKHR pDestroySwapchainKHR;
static PFN_vkGetSwapchainImagesKHR pGetSwapchainImagesKHR;
static PFN_vkCreateImageView pCreateImageView;
static PFN_vkDestroyImageView pDestroyImageView;
static PFN_vkCreateRenderPass pCreateRenderPass;
static PFN_vkDestroyRenderPass pDestroyRenderPass;
static PFN_vkCreateFramebuffer pCreateFramebuffer;
static PFN_vkDestroyFramebuffer pDestroyFramebuffer;
static PFN_vkCreateCommandPool pCreateCommandPool;
static PFN_vkDestroyCommandPool pDestroyCommandPool;
static PFN_vkAllocateCommandBuffers pAllocateCommandBuffers;
static PFN_vkResetCommandPool pResetCommandPool;
static PFN_vkBeginCommandBuffer pBeginCommandBuffer;
static PFN_vkEndCommandBuffer pEndCommandBuffer;
static PFN_vkCmdBeginRenderPass pCmdBeginRenderPass;
static PFN_vkCmdEndRenderPass pCmdEndRenderPass;
static PFN_vkCreateSemaphore pCreateSemaphore;
static PFN_vkDestroySemaphore pDestroySemaphore;
static PFN_vkCreateFence pCreateFence;
static PFN_vkDestroyFence pDestroyFence;
static PFN_vkWaitForFences pWaitForFences;
static PFN_vkResetFences pResetFences;
static PFN_vkAcquireNextImageKHR pAcquireNextImageKHR;
static PFN_vkQueueSubmit pQueueSubmit;
static PFN_vkQueueWaitIdle pQueueWaitIdle;
static PFN_vkQueuePresentKHR pQueuePresentKHR;
static PFN_vkDeviceWaitIdle pDeviceWaitIdle;
static PFN_vkDestroyDevice pDestroyDevice;
static PFN_vkCreateShaderModule pCreateShaderModule;
static PFN_vkDestroyShaderModule pDestroyShaderModule;
static PFN_vkCreatePipelineLayout pCreatePipelineLayout;
static PFN_vkDestroyPipelineLayout pDestroyPipelineLayout;
static PFN_vkCreateGraphicsPipelines pCreateGraphicsPipelines;
static PFN_vkDestroyPipeline pDestroyPipeline;
static PFN_vkCreateBuffer pCreateBuffer;
static PFN_vkDestroyBuffer pDestroyBuffer;
static PFN_vkGetBufferMemoryRequirements pGetBufferMemoryRequirements;
static PFN_vkAllocateMemory pAllocateMemory;
static PFN_vkFreeMemory pFreeMemory;
static PFN_vkBindBufferMemory pBindBufferMemory;
static PFN_vkMapMemory pMapMemory;
static PFN_vkCmdBindPipeline pCmdBindPipeline;
static PFN_vkCmdBindVertexBuffers pCmdBindVertexBuffers;
static PFN_vkCmdPushConstants pCmdPushConstants;
static PFN_vkCmdSetViewport pCmdSetViewport;
static PFN_vkCmdSetScissor pCmdSetScissor;
static PFN_vkCmdDraw pCmdDraw;

static void setError (const char *message) {
  if (active) {
    snprintf(active->lastError, sizeof(active->lastError), "%s", message);
  }
  LOGE("%s", message);
}

static int loadLoader (void) {
  if (loaderReady) {
    return 1;
  }
  loaderHandle = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
  if (!loaderHandle) {
    LOGE("libvulkan.so is not available: %s", dlerror());
    return 0;
  }
  loader.GetInstanceProcAddr = (PFN_vkGetInstanceProcAddr) dlsym(loaderHandle, "vkGetInstanceProcAddr");
  if (!loader.GetInstanceProcAddr) {
    LOGE("vkGetInstanceProcAddr is missing");
    return 0;
  }
  loaderReady = 1;
  return 1;
}

static int loadInstanceFunctions (VkInstance instance) {
  #define GIPA(suffix) \
    if (!(p##suffix = (PFN_vk##suffix) loader.GetInstanceProcAddr(instance, "vk" #suffix))) { \
      LOGE("missing %s", "vk" #suffix); return 0; }

  pGetDeviceProcAddr = (PFN_vkGetDeviceProcAddr) loader.GetInstanceProcAddr(instance, "vkGetDeviceProcAddr");
  GIPA(CreateAndroidSurfaceKHR)
  GIPA(DestroySurfaceKHR)
  GIPA(EnumeratePhysicalDevices)
  GIPA(GetPhysicalDeviceProperties)
  GIPA(GetPhysicalDeviceMemoryProperties)
  GIPA(GetPhysicalDeviceQueueFamilyProperties)
  GIPA(GetPhysicalDeviceSurfaceSupportKHR)
  GIPA(GetPhysicalDeviceSurfaceCapabilitiesKHR)
  GIPA(GetPhysicalDeviceSurfaceFormatsKHR)
  GIPA(CreateDevice)
  GIPA(DestroyInstance)
  #undef GIPA
  return pGetDeviceProcAddr != NULL;
}

static int loadDeviceFunctions (VkDevice device) {
  #define GDPA(suffix) \
    if (!(p##suffix = (PFN_vk##suffix) loader.GetDeviceProcAddr(device, "vk" #suffix))) { \
      LOGE("missing %s", "vk" #suffix); return 0; }

  GDPA(GetDeviceQueue)
  GDPA(CreateSwapchainKHR)
  GDPA(DestroySwapchainKHR)
  GDPA(GetSwapchainImagesKHR)
  GDPA(CreateImageView)
  GDPA(DestroyImageView)
  GDPA(CreateRenderPass)
  GDPA(DestroyRenderPass)
  GDPA(CreateFramebuffer)
  GDPA(DestroyFramebuffer)
  GDPA(CreateCommandPool)
  GDPA(DestroyCommandPool)
  GDPA(AllocateCommandBuffers)
  GDPA(ResetCommandPool)
  GDPA(BeginCommandBuffer)
  GDPA(EndCommandBuffer)
  GDPA(CmdBeginRenderPass)
  GDPA(CmdEndRenderPass)
  GDPA(CreateSemaphore)
  GDPA(DestroySemaphore)
  GDPA(CreateFence)
  GDPA(DestroyFence)
  GDPA(WaitForFences)
  GDPA(ResetFences)
  GDPA(AcquireNextImageKHR)
  GDPA(QueueSubmit)
  GDPA(QueueWaitIdle)
  GDPA(QueuePresentKHR)
  GDPA(DeviceWaitIdle)
  GDPA(DestroyDevice)
  GDPA(CreateShaderModule)
  GDPA(DestroyShaderModule)
  GDPA(CreatePipelineLayout)
  GDPA(DestroyPipelineLayout)
  GDPA(CreateGraphicsPipelines)
  GDPA(DestroyPipeline)
  GDPA(CreateBuffer)
  GDPA(DestroyBuffer)
  GDPA(GetBufferMemoryRequirements)
  GDPA(AllocateMemory)
  GDPA(FreeMemory)
  GDPA(BindBufferMemory)
  GDPA(MapMemory)
  GDPA(CmdBindPipeline)
  GDPA(CmdBindVertexBuffers)
  GDPA(CmdPushConstants)
  GDPA(CmdSetViewport)
  GDPA(CmdSetScissor)
  GDPA(CmdDraw)
  #undef GDPA
  return 1;
}

/* ------------------------------------------------------------------ probe */

JNIEXPORT jstring JNICALL
Java_org_thunderdog_challegram_auth_VulkanSurfaceView_nativeProbe (JNIEnv *env, jclass clazz) {
  (void) clazz;
  if (!loadLoader()) {
    return (*env)->NewStringUTF(env, "libvulkan.so not found");
  }
  VkApplicationInfo app = {0};
  app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
  app.pApplicationName = "Telefer";
  app.apiVersion = VK_API_VERSION_1_0;

  const char *extensions[] = { VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME };
  VkInstanceCreateInfo info = {0};
  info.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
  info.pApplicationInfo = &app;
  info.enabledExtensionCount = 2;
  info.ppEnabledExtensionNames = extensions;

  PFN_vkCreateInstance createInstance =
    (PFN_vkCreateInstance) loader.GetInstanceProcAddr(NULL, "vkCreateInstance");
  if (!createInstance) {
    return (*env)->NewStringUTF(env, "vkCreateInstance is missing");
  }
  VkInstance instance = VK_NULL_HANDLE;
  VkResult result = createInstance(&info, NULL, &instance);
  if (result != VK_SUCCESS) {
    char buffer[128];
    snprintf(buffer, sizeof(buffer), "vkCreateInstance failed: %d", result);
    return (*env)->NewStringUTF(env, buffer);
  }
  if (!loadInstanceFunctions(instance)) {
    return (*env)->NewStringUTF(env, "instance functions are missing");
  }

  uint32_t count = 0;
  pEnumeratePhysicalDevices(instance, &count, NULL);
  if (count == 0) {
    pDestroyInstance(instance, NULL);
    return (*env)->NewStringUTF(env, "no Vulkan devices");
  }
  VkPhysicalDevice *devices = malloc(sizeof(VkPhysicalDevice) * count);
  pEnumeratePhysicalDevices(instance, &count, devices);

  char buffer[512];
  VkPhysicalDeviceProperties properties;
  pGetPhysicalDeviceProperties(devices[0], &properties);
  snprintf(buffer, sizeof(buffer), "Vulkan %u.%u.%u · %s",
    VK_VERSION_MAJOR(properties.apiVersion),
    VK_VERSION_MINOR(properties.apiVersion),
    VK_VERSION_PATCH(properties.apiVersion),
    properties.deviceName);
  free(devices);
  pDestroyInstance(instance, NULL);
  return (*env)->NewStringUTF(env, buffer);
}

/* ---------------------------------------------------------------- surface */

static int createVertexBuffer (Renderer *r);
static int createPipeline (Renderer *r);

static void destroySwapchain (Renderer *r) {
  if (!r->device) {
    return;
  }
  pDeviceWaitIdle(r->device);
  if (r->framebuffers) {
    for (uint32_t i = 0; i < r->imageCount; i++) {
      if (r->framebuffers[i]) pDestroyFramebuffer(r->device, r->framebuffers[i], NULL);
    }
    free(r->framebuffers);
    r->framebuffers = NULL;
  }
  if (r->views) {
    for (uint32_t i = 0; i < r->imageCount; i++) {
      if (r->views[i]) pDestroyImageView(r->device, r->views[i], NULL);
    }
    free(r->views);
    r->views = NULL;
  }
  if (r->images) {
    free(r->images);
    r->images = NULL;
  }
  if (r->pipeline) {
    pDestroyPipeline(r->device, r->pipeline, NULL);
    r->pipeline = VK_NULL_HANDLE;
  }
  if (r->pipelineLayout) {
    pDestroyPipelineLayout(r->device, r->pipelineLayout, NULL);
    r->pipelineLayout = VK_NULL_HANDLE;
  }
  if (r->vertexBuffer) {
    pDestroyBuffer(r->device, r->vertexBuffer, NULL);
    r->vertexBuffer = VK_NULL_HANDLE;
  }
  if (r->vertexMemory) {
    pFreeMemory(r->device, r->vertexMemory, NULL);
    r->vertexMemory = VK_NULL_HANDLE;
  }
  if (r->renderPass) {
    pDestroyRenderPass(r->device, r->renderPass, NULL);
    r->renderPass = VK_NULL_HANDLE;
  }
  if (r->swapchain) {
    pDestroySwapchainKHR(r->device, r->swapchain, NULL);
    r->swapchain = VK_NULL_HANDLE;
  }
  r->imageCount = 0;
}

static int createRenderPass (Renderer *r) {
  VkAttachmentDescription color = {0};
  color.format = r->format;
  color.samples = VK_SAMPLE_COUNT_1_BIT;
  color.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
  color.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
  color.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
  color.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
  color.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
  color.finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;

  VkAttachmentReference reference = {0};
  reference.attachment = 0;
  reference.layout = VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;

  VkSubpassDescription subpass = {0};
  subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
  subpass.colorAttachmentCount = 1;
  subpass.pColorAttachments = &reference;

  VkRenderPassCreateInfo info = {0};
  info.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
  info.attachmentCount = 1;
  info.pAttachments = &color;
  info.subpassCount = 1;
  info.pSubpasses = &subpass;

  VkResult result = pCreateRenderPass(r->device, &info, NULL, &r->renderPass);
  if (result != VK_SUCCESS) {
    setError("vkCreateRenderPass failed");
    return 0;
  }
  return 1;
}

static int createSwapchain (Renderer *r) {
  VkSurfaceCapabilitiesKHR caps;
  if (pGetPhysicalDeviceSurfaceCapabilitiesKHR(r->physical, r->surface, &caps) != VK_SUCCESS) {
    setError("surface caps failed");
    return 0;
  }

  uint32_t formatCount = 0;
  pGetPhysicalDeviceSurfaceFormatsKHR(r->physical, r->surface, &formatCount, NULL);
  if (formatCount == 0) {
    setError("no surface formats");
    return 0;
  }
  VkSurfaceFormatKHR *formats = malloc(sizeof(VkSurfaceFormatKHR) * formatCount);
  pGetPhysicalDeviceSurfaceFormatsKHR(r->physical, r->surface, &formatCount, formats);
  r->format = formats[0].format;
  r->colorSpace = formats[0].colorSpace;
  for (uint32_t i = 0; i < formatCount; i++) {
    if (formats[i].format == VK_FORMAT_B8G8R8A8_UNORM || formats[i].format == VK_FORMAT_R8G8B8A8_UNORM) {
      r->format = formats[i].format;
      r->colorSpace = formats[i].colorSpace;
      break;
    }
  }
  free(formats);

  VkExtent2D extent = caps.currentExtent;
  if (extent.width == UINT32_MAX || extent.height == UINT32_MAX) {
    int32_t width = ANativeWindow_getWidth(r->window);
    int32_t height = ANativeWindow_getHeight(r->window);
    extent.width = (uint32_t) width;
    extent.height = (uint32_t) height;
  }
  if (extent.width == 0 || extent.height == 0) {
    setError("surface is empty");
    return 0;
  }
  r->extent = extent;

  uint32_t imageCount = caps.minImageCount + 1;
  if (caps.maxImageCount > 0 && imageCount > caps.maxImageCount) {
    imageCount = caps.maxImageCount;
  }

  VkSwapchainCreateInfoKHR info = {0};
  info.sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR;
  info.surface = r->surface;
  info.minImageCount = imageCount;
  info.imageFormat = r->format;
  info.imageColorSpace = r->colorSpace;
  info.imageExtent = extent;
  info.imageArrayLayers = 1;
  info.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
  info.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
  info.preTransform = caps.currentTransform;
  info.compositeAlpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
  info.presentMode = VK_PRESENT_MODE_FIFO_KHR;
  info.clipped = VK_TRUE;
  info.oldSwapchain = VK_NULL_HANDLE;

  VkResult result = pCreateSwapchainKHR(r->device, &info, NULL, &r->swapchain);
  if (result != VK_SUCCESS) {
    setError("vkCreateSwapchainKHR failed");
    return 0;
  }

  pGetSwapchainImagesKHR(r->device, r->swapchain, &imageCount, NULL);
  r->imageCount = imageCount;
  r->images = calloc(imageCount, sizeof(VkImage));
  r->views = calloc(imageCount, sizeof(VkImageView));
  r->framebuffers = calloc(imageCount, sizeof(VkFramebuffer));
  pGetSwapchainImagesKHR(r->device, r->swapchain, &imageCount, r->images);

  if (!createRenderPass(r)) {
    return 0;
  }

  for (uint32_t i = 0; i < imageCount; i++) {
    VkImageViewCreateInfo viewInfo = {0};
    viewInfo.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    viewInfo.image = r->images[i];
    viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewInfo.format = r->format;
    viewInfo.subresourceRange.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
    viewInfo.subresourceRange.levelCount = 1;
    viewInfo.subresourceRange.layerCount = 1;
    if (pCreateImageView(r->device, &viewInfo, NULL, &r->views[i]) != VK_SUCCESS) {
      setError("vkCreateImageView failed");
      return 0;
    }

    VkFramebufferCreateInfo framebufferInfo = {0};
    framebufferInfo.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
    framebufferInfo.renderPass = r->renderPass;
    framebufferInfo.attachmentCount = 1;
    framebufferInfo.pAttachments = &r->views[i];
    framebufferInfo.width = extent.width;
    framebufferInfo.height = extent.height;
    framebufferInfo.layers = 1;
    if (pCreateFramebuffer(r->device, &framebufferInfo, NULL, &r->framebuffers[i]) != VK_SUCCESS) {
      setError("vkCreateFramebuffer failed");
      return 0;
    }
  }

  if (!r->pipeline) {
    if (!createVertexBuffer(r) || !createPipeline(r)) {
      return 0;
    }
  }
  r->viewportExtent = extent;

  LOGI("swapchain %ux%u, %u images, format %d", extent.width, extent.height, imageCount, r->format);
  return 1;
}


/* ------------------------------------------------------------- pipeline */

static VkShaderModule createShaderModule (Renderer *r, const uint32_t *code, size_t words) {
  VkShaderModuleCreateInfo info = {0};
  info.sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
  info.codeSize = words * sizeof(uint32_t);
  info.pCode = code;
  VkShaderModule module = VK_NULL_HANDLE;
  if (pCreateShaderModule(r->device, &info, NULL, &module) != VK_SUCCESS) {
    return VK_NULL_HANDLE;
  }
  return module;
}

static int createVertexBuffer (Renderer *r) {
  const float vertices[6] = { -1.0f, -1.0f, 3.0f, -1.0f, -1.0f, 3.0f };

  VkBufferCreateInfo bufferInfo = {0};
  bufferInfo.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
  bufferInfo.size = sizeof(vertices);
  bufferInfo.usage = VK_BUFFER_USAGE_VERTEX_BUFFER_BIT;
  bufferInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
  if (pCreateBuffer(r->device, &bufferInfo, NULL, &r->vertexBuffer) != VK_SUCCESS) {
    setError("vkCreateBuffer failed");
    return 0;
  }

  VkMemoryRequirements requirements;
  pGetBufferMemoryRequirements(r->device, r->vertexBuffer, &requirements);

  VkPhysicalDeviceMemoryProperties memory;
  pGetPhysicalDeviceMemoryProperties(r->physical, &memory);
  uint32_t typeIndex = UINT32_MAX;
  VkMemoryPropertyFlags wanted = VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
  for (uint32_t i = 0; i < memory.memoryTypeCount; i++) {
    if ((requirements.memoryTypeBits & (1u << i)) &&
        (memory.memoryTypes[i].propertyFlags & wanted) == wanted) {
      typeIndex = i;
      break;
    }
  }
  if (typeIndex == UINT32_MAX) {
    setError("no host visible memory type");
    return 0;
  }

  VkMemoryAllocateInfo allocInfo = {0};
  allocInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
  allocInfo.allocationSize = requirements.size;
  allocInfo.memoryTypeIndex = typeIndex;
  if (pAllocateMemory(r->device, &allocInfo, NULL, &r->vertexMemory) != VK_SUCCESS) {
    setError("vkAllocateMemory failed");
    return 0;
  }
  if (pBindBufferMemory(r->device, r->vertexBuffer, r->vertexMemory, 0) != VK_SUCCESS) {
    setError("vkBindBufferMemory failed");
    return 0;
  }
  void *mapped = NULL;
  if (pMapMemory(r->device, r->vertexMemory, 0, sizeof(vertices), 0, &mapped) != VK_SUCCESS) {
    setError("vkMapMemory failed");
    return 0;
  }
  memcpy(mapped, vertices, sizeof(vertices));
  return 1;
}

static int createPipeline (Renderer *r) {
  r->vertexModule = createShaderModule(r, telefer_vertex_spirv,
    sizeof(telefer_vertex_spirv) / sizeof(uint32_t));
  r->fragmentModule = createShaderModule(r, telefer_fragment_spirv,
    sizeof(telefer_fragment_spirv) / sizeof(uint32_t));
  if (!r->vertexModule || !r->fragmentModule) {
    setError("shader module failed");
    return 0;
  }

  VkPushConstantRange range;
  range.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
  range.offset = 0;
  range.size = telefer_push_constant_size;

  VkPipelineLayoutCreateInfo layoutInfo = {0};
  layoutInfo.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
  layoutInfo.pushConstantRangeCount = 1;
  layoutInfo.pPushConstantRanges = &range;
  if (pCreatePipelineLayout(r->device, &layoutInfo, NULL, &r->pipelineLayout) != VK_SUCCESS) {
    setError("pipeline layout failed");
    return 0;
  }

  VkPipelineShaderStageCreateInfo stages[2] = {0};
  stages[0].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
  stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
  stages[0].module = r->vertexModule;
  stages[0].pName = "main";
  stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
  stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
  stages[1].module = r->fragmentModule;
  stages[1].pName = "main";

  VkVertexInputBindingDescription binding = {0};
  binding.binding = 0;
  binding.stride = sizeof(float) * 2;
  binding.inputRate = VK_VERTEX_INPUT_RATE_VERTEX;

  VkVertexInputAttributeDescription attribute = {0};
  attribute.location = 0;
  attribute.binding = 0;
  attribute.format = VK_FORMAT_R32G32_SFLOAT;
  attribute.offset = 0;

  VkPipelineVertexInputStateCreateInfo vertexInput = {0};
  vertexInput.sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
  vertexInput.vertexBindingDescriptionCount = 1;
  vertexInput.pVertexBindingDescriptions = &binding;
  vertexInput.vertexAttributeDescriptionCount = 1;
  vertexInput.pVertexAttributeDescriptions = &attribute;

  VkPipelineInputAssemblyStateCreateInfo assembly = {0};
  assembly.sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO;
  assembly.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;

  VkPipelineViewportStateCreateInfo viewportState = {0};
  viewportState.sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO;
  viewportState.viewportCount = 1;
  viewportState.scissorCount = 1;

  VkPipelineRasterizationStateCreateInfo raster = {0};
  raster.sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO;
  raster.polygonMode = VK_POLYGON_MODE_FILL;
  raster.cullMode = VK_CULL_MODE_NONE;
  raster.frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE;
  raster.lineWidth = 1.0f;

  VkPipelineMultisampleStateCreateInfo multisample = {0};
  multisample.sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO;
  multisample.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;

  VkPipelineColorBlendAttachmentState blendAttachment = {0};
  blendAttachment.colorWriteMask = 0xF;
  blendAttachment.blendEnable = VK_FALSE;

  VkPipelineColorBlendStateCreateInfo blend = {0};
  blend.sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO;
  blend.attachmentCount = 1;
  blend.pAttachments = &blendAttachment;

  VkDynamicState dynamicStates[2] = { VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR };
  VkPipelineDynamicStateCreateInfo dynamic = {0};
  dynamic.sType = VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO;
  dynamic.dynamicStateCount = 2;
  dynamic.pDynamicStates = dynamicStates;

  VkGraphicsPipelineCreateInfo pipelineInfo = {0};
  pipelineInfo.sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
  pipelineInfo.stageCount = 2;
  pipelineInfo.pStages = stages;
  pipelineInfo.pVertexInputState = &vertexInput;
  pipelineInfo.pInputAssemblyState = &assembly;
  pipelineInfo.pViewportState = &viewportState;
  pipelineInfo.pRasterizationState = &raster;
  pipelineInfo.pMultisampleState = &multisample;
  pipelineInfo.pColorBlendState = &blend;
  pipelineInfo.pDynamicState = &dynamic;
  pipelineInfo.layout = r->pipelineLayout;
  pipelineInfo.renderPass = r->renderPass;
  pipelineInfo.subpass = 0;

  if (pCreateGraphicsPipelines(r->device, VK_NULL_HANDLE, 1, &pipelineInfo, NULL, &r->pipeline) != VK_SUCCESS) {
    setError("vkCreateGraphicsPipelines failed");
    return 0;
  }
  return 1;
}

static void destroyRenderer (Renderer *r) {
  if (!r) {
    return;
  }
  if (r->device) {
    destroySwapchain(r);
    if (r->commandPool && pDestroyCommandPool) pDestroyCommandPool(r->device, r->commandPool, NULL);
    if (r->imageAvailable && pDestroySemaphore) pDestroySemaphore(r->device, r->imageAvailable, NULL);
    if (r->renderFinished && pDestroySemaphore) pDestroySemaphore(r->device, r->renderFinished, NULL);
    if (r->fence && pDestroyFence) pDestroyFence(r->device, r->fence, NULL);
    if (r->vertexModule && pDestroyShaderModule) pDestroyShaderModule(r->device, r->vertexModule, NULL);
    if (r->fragmentModule && pDestroyShaderModule) pDestroyShaderModule(r->device, r->fragmentModule, NULL);
    if (pDestroyDevice) pDestroyDevice(r->device, NULL);
  }
  if (r->instance) {
    if (r->surface && pDestroySurfaceKHR) pDestroySurfaceKHR(r->instance, r->surface, NULL);
    if (pDestroyInstance) pDestroyInstance(r->instance, NULL);
  }
  if (r->window) {
    ANativeWindow_release(r->window);
  }
  free(r);
}

JNIEXPORT jlong JNICALL
Java_org_thunderdog_challegram_auth_VulkanSurfaceView_nativeCreate (JNIEnv *env, jclass clazz, jobject jsurface) {
  (void) clazz;
  if (!loadLoader()) {
    return 0;
  }

  Renderer *r = calloc(1, sizeof(Renderer));
  if (!r) {
    return 0;
  }
  active = r;

  VkApplicationInfo app = {0};
  app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
  app.pApplicationName = "Telefer";
  app.apiVersion = VK_API_VERSION_1_0;

  const char *extensions[] = { VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME };
  VkInstanceCreateInfo instanceInfo = {0};
  instanceInfo.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
  instanceInfo.pApplicationInfo = &app;
  instanceInfo.enabledExtensionCount = 2;
  instanceInfo.ppEnabledExtensionNames = extensions;

  PFN_vkCreateInstance createInstance =
    (PFN_vkCreateInstance) loader.GetInstanceProcAddr(NULL, "vkCreateInstance");
  if (!createInstance || createInstance(&instanceInfo, NULL, &r->instance) != VK_SUCCESS) {
    setError("vkCreateInstance failed");
    destroyRenderer(r);
    return 0;
  }
  if (!loadInstanceFunctions(r->instance)) {
    setError("instance functions are missing");
    destroyRenderer(r);
    return 0;
  }

  r->window = ANativeWindow_fromSurface(env, jsurface);
  if (!r->window) {
    setError("ANativeWindow_fromSurface failed");
    destroyRenderer(r);
    return 0;
  }

  VkAndroidSurfaceCreateInfoKHR surfaceInfo = {0};
  surfaceInfo.sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
  surfaceInfo.window = r->window;
  if (pCreateAndroidSurfaceKHR(r->instance, &surfaceInfo, NULL, &r->surface) != VK_SUCCESS) {
    setError("vkCreateAndroidSurfaceKHR failed");
    destroyRenderer(r);
    return 0;
  }

  uint32_t deviceCount = 0;
  pEnumeratePhysicalDevices(r->instance, &deviceCount, NULL);
  if (deviceCount == 0) {
    setError("no Vulkan devices");
    destroyRenderer(r);
    return 0;
  }
  VkPhysicalDevice *devices = malloc(sizeof(VkPhysicalDevice) * deviceCount);
  pEnumeratePhysicalDevices(r->instance, &deviceCount, devices);
  r->physical = VK_NULL_HANDLE;

  for (uint32_t d = 0; d < deviceCount && !r->physical; d++) {
    uint32_t familyCount = 0;
    pGetPhysicalDeviceQueueFamilyProperties(devices[d], &familyCount, NULL);
    if (familyCount == 0) continue;
    VkQueueFamilyProperties *families = malloc(sizeof(VkQueueFamilyProperties) * familyCount);
    pGetPhysicalDeviceQueueFamilyProperties(devices[d], &familyCount, families);
    for (uint32_t f = 0; f < familyCount; f++) {
      VkBool32 supportsPresent = VK_FALSE;
      pGetPhysicalDeviceSurfaceSupportKHR(devices[d], f, r->surface, &supportsPresent);
      if ((families[f].queueFlags & VK_QUEUE_GRAPHICS_BIT) && supportsPresent) {
        r->physical = devices[d];
        r->queueFamily = f;
        break;
      }
    }
    free(families);
  }
  free(devices);

  if (!r->physical) {
    setError("no queue family with graphics + present");
    destroyRenderer(r);
    return 0;
  }

  VkPhysicalDeviceProperties properties;
  pGetPhysicalDeviceProperties(r->physical, &properties);
  snprintf(r->deviceName, sizeof(r->deviceName), "%s", properties.deviceName);
  r->apiVersion = properties.apiVersion;

  float priority = 1.0f;
  VkDeviceQueueCreateInfo queueInfo = {0};
  queueInfo.sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
  queueInfo.queueFamilyIndex = r->queueFamily;
  queueInfo.queueCount = 1;
  queueInfo.pQueuePriorities = &priority;

  const char *deviceExtensions[] = { VK_KHR_SWAPCHAIN_EXTENSION_NAME };
  VkDeviceCreateInfo deviceInfo = {0};
  deviceInfo.sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
  deviceInfo.queueCreateInfoCount = 1;
  deviceInfo.pQueueCreateInfos = &queueInfo;
  deviceInfo.enabledExtensionCount = 1;
  deviceInfo.ppEnabledExtensionNames = deviceExtensions;

  if (pCreateDevice(r->physical, &deviceInfo, NULL, &r->device) != VK_SUCCESS) {
    setError("vkCreateDevice failed");
    destroyRenderer(r);
    return 0;
  }
  if (!loadDeviceFunctions(r->device)) {
    setError("device functions are missing");
    destroyRenderer(r);
    return 0;
  }
  pGetDeviceQueue(r->device, r->queueFamily, 0, &r->queue);

  VkCommandPoolCreateInfo poolInfo = {0};
  poolInfo.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
  poolInfo.queueFamilyIndex = r->queueFamily;
  if (pCreateCommandPool(r->device, &poolInfo, NULL, &r->commandPool) != VK_SUCCESS) {
    setError("vkCreateCommandPool failed");
    destroyRenderer(r);
    return 0;
  }
  VkCommandBufferAllocateInfo allocInfo = {0};
  allocInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
  allocInfo.commandPool = r->commandPool;
  allocInfo.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
  allocInfo.commandBufferCount = 1;
  if (pAllocateCommandBuffers(r->device, &allocInfo, &r->commandBuffer) != VK_SUCCESS) {
    setError("vkAllocateCommandBuffers failed");
    destroyRenderer(r);
    return 0;
  }

  VkSemaphoreCreateInfo semaphoreInfo = {0};
  semaphoreInfo.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
  pCreateSemaphore(r->device, &semaphoreInfo, NULL, &r->imageAvailable);
  pCreateSemaphore(r->device, &semaphoreInfo, NULL, &r->renderFinished);

  VkFenceCreateInfo fenceInfo = {0};
  fenceInfo.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
  fenceInfo.flags = VK_FENCE_CREATE_SIGNALED_BIT;
  if (pCreateFence(r->device, &fenceInfo, NULL, &r->fence) != VK_SUCCESS) {
    setError("vkCreateFence failed");
    destroyRenderer(r);
    return 0;
  }

  if (!createSwapchain(r)) {
    destroyRenderer(r);
    return 0;
  }

  LOGI("Vulkan ready: %s", r->deviceName);
  return (jlong) (uintptr_t) r;
}

JNIEXPORT void JNICALL
Java_org_thunderdog_challegram_auth_VulkanSurfaceView_nativeTouch (JNIEnv *env, jclass clazz, jlong handle, jfloat x, jfloat y, jint action) {
  (void) env;
  (void) clazz;
  Renderer *r = (Renderer *) (uintptr_t) handle;
  if (!r) {
    return;
  }
  /* action: 0 = down, 1 = move, 2 = up/cancel */
  if (action == 0) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    r->rippleX = x;
    r->rippleY = y;
    r->rippleStartNs = (int64_t) ts.tv_sec * 1000000000LL + ts.tv_nsec;
    r->rippleActive = 1;
  } else if (action == 1) {
    r->rippleX = x;
    r->rippleY = y;
  }
}

JNIEXPORT jstring JNICALL
Java_org_thunderdog_challegram_auth_VulkanSurfaceView_nativeDescribe (JNIEnv *env, jclass clazz, jlong handle) {
  (void) clazz;
  Renderer *r = (Renderer *) (uintptr_t) handle;
  if (!r) {
    return NULL;
  }
  char buffer[512];
  snprintf(buffer, sizeof(buffer), "%s · %ux%u · %u буферов",
    r->deviceName, r->extent.width, r->extent.height, r->imageCount);
  return (*env)->NewStringUTF(env, buffer);
}

JNIEXPORT jstring JNICALL
Java_org_thunderdog_challegram_auth_VulkanSurfaceView_nativeLastError (JNIEnv *env, jclass clazz) {
  (void) clazz;
  if (!active || active->lastError[0] == '\0') {
    return NULL;
  }
  return (*env)->NewStringUTF(env, active->lastError);
}

/* Returns 1 — frame presented, 0 — swapchain recreated, -1 — failure. */
JNIEXPORT jint JNICALL
Java_org_thunderdog_challegram_auth_VulkanSurfaceView_nativeRenderFrame (JNIEnv *env, jclass clazz, jlong handle, jfloat pulse) {
  (void) env;
  (void) clazz;
  Renderer *r = (Renderer *) (uintptr_t) handle;
  if (!r || !r->device || !r->swapchain) {
    return -1;
  }

  struct timespec now_ts;
  clock_gettime(CLOCK_MONOTONIC, &now_ts);
  int64_t now = (int64_t) now_ts.tv_sec * 1000000000LL + now_ts.tv_nsec;

  pWaitForFences(r->device, 1, &r->fence, VK_TRUE, UINT64_MAX);

  uint32_t imageIndex = 0;
  VkResult acquire = pAcquireNextImageKHR(r->device, r->swapchain, UINT64_MAX, r->imageAvailable, VK_NULL_HANDLE, &imageIndex);
  if (acquire == VK_ERROR_OUT_OF_DATE_KHR) {
    destroySwapchain(r);
    return createSwapchain(r) ? 0 : -1;
  }
  if (acquire != VK_SUCCESS && acquire != VK_SUBOPTIMAL_KHR) {
    setError("vkAcquireNextImageKHR failed");
    return -1;
  }

  pResetFences(r->device, 1, &r->fence);
  pResetCommandPool(r->device, r->commandPool, 0);

  VkCommandBufferBeginInfo beginInfo = {0};
  beginInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
  beginInfo.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
  pBeginCommandBuffer(r->commandBuffer, &beginInfo);

  // Base #191919 with a slow pulse, so it is obvious the frames are native.
  float base = 0.098f;
  float wave = 0.012f * pulse;
  VkClearValue clear;
  clear.color.float32[0] = base;
  clear.color.float32[1] = base + wave * 0.4f;
  clear.color.float32[2] = base + wave;
  clear.color.float32[3] = 1.0f;

  VkRenderPassBeginInfo passInfo = {0};
  passInfo.sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO;
  passInfo.renderPass = r->renderPass;
  passInfo.framebuffer = r->framebuffers[imageIndex];
  passInfo.renderArea.extent = r->extent;
  passInfo.clearValueCount = 1;
  passInfo.pClearValues = &clear;
  pCmdBeginRenderPass(r->commandBuffer, &passInfo, VK_SUBPASS_CONTENTS_INLINE);

  if (r->pipeline) {
    VkViewport viewport = {0};
    viewport.width = (float) r->extent.width;
    viewport.height = (float) r->extent.height;
    viewport.maxDepth = 1.0f;
    pCmdSetViewport(r->commandBuffer, 0, 1, &viewport);

    VkRect2D scissor = {0};
    scissor.extent = r->extent;
    pCmdSetScissor(r->commandBuffer, 0, 1, &scissor);

    float width = (float) r->extent.width;
    float height = (float) r->extent.height;

    PushConstants constants;
    memset(&constants, 0, sizeof(constants));
    constants.center[0] = width * 0.5f;
    constants.center[1] = height * 0.56f;
    constants.half[0] = width * 0.40f;
    constants.half[1] = height * 0.045f;
    constants.radius = constants.half[1];
    constants.rippleCenter[0] = r->rippleX;
    constants.rippleCenter[1] = r->rippleY;
    constants.rippleRadius = 0.0f;
    constants.rippleAlpha = 0.0f;
    constants.bg[0] = 0.098f;
    constants.bg[1] = 0.098f;
    constants.bg[2] = 0.098f;
    constants.bg[3] = 1.0f;
    constants.button[0] = 0.157f;
    constants.button[1] = 0.157f;
    constants.button[2] = 0.157f;
    constants.button[3] = 1.0f;

    if (r->rippleActive) {
      int64_t elapsed = now - r->rippleStartNs;
      float progress = (float) elapsed / 550000000.0f; /* 550 ms */
      if (progress >= 1.0f) {
        r->rippleActive = 0;
      } else {
        if (progress < 0.0f) {
          progress = 0.0f;
        }
        float maxRadius = (width > height ? width : height) * 0.35f;
        constants.rippleRadius = maxRadius * progress;
        constants.rippleAlpha = 0.45f * (1.0f - progress) * (1.0f - progress);
      }
    }

    pCmdBindPipeline(r->commandBuffer, VK_PIPELINE_BIND_POINT_GRAPHICS, r->pipeline);
    pCmdPushConstants(r->commandBuffer, r->pipelineLayout, VK_SHADER_STAGE_FRAGMENT_BIT,
      0, sizeof(constants), &constants);
    VkDeviceSize offset = 0;
    pCmdBindVertexBuffers(r->commandBuffer, 0, 1, &r->vertexBuffer, &offset);
    pCmdDraw(r->commandBuffer, 3, 1, 0, 0);
  }

  pCmdEndRenderPass(r->commandBuffer);
  pEndCommandBuffer(r->commandBuffer);

  VkPipelineStageFlags waitStage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
  VkSubmitInfo submit = {0};
  submit.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
  submit.waitSemaphoreCount = 1;
  submit.pWaitSemaphores = &r->imageAvailable;
  submit.pWaitDstStageMask = &waitStage;
  submit.commandBufferCount = 1;
  submit.pCommandBuffers = &r->commandBuffer;
  submit.signalSemaphoreCount = 1;
  submit.pSignalSemaphores = &r->renderFinished;

  if (pQueueSubmit(r->queue, 1, &submit, r->fence) != VK_SUCCESS) {
    setError("vkQueueSubmit failed");
    return -1;
  }

  VkPresentInfoKHR present = {0};
  present.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR;
  present.waitSemaphoreCount = 1;
  present.pWaitSemaphores = &r->renderFinished;
  present.swapchainCount = 1;
  present.pSwapchains = &r->swapchain;
  present.pImageIndices = &imageIndex;

  VkResult presented = pQueuePresentKHR(r->queue, &present);
  if (presented == VK_ERROR_OUT_OF_DATE_KHR || presented == VK_SUBOPTIMAL_KHR) {
    destroySwapchain(r);
    return createSwapchain(r) ? 0 : -1;
  }
  if (presented != VK_SUCCESS) {
    setError("vkQueuePresentKHR failed");
    return -1;
  }
  return 1;
}

JNIEXPORT void JNICALL
Java_org_thunderdog_challegram_auth_VulkanSurfaceView_nativeDestroy (JNIEnv *env, jclass clazz, jlong handle) {
  (void) env;
  (void) clazz;
  Renderer *r = (Renderer *) (uintptr_t) handle;
  if (!r) {
    return;
  }
  if (active == r) {
    active = NULL;
  }
  destroyRenderer(r);
  LOGI("renderer destroyed");
}
