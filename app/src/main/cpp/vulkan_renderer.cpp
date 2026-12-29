#include "vulkan_renderer.h"
#include <algorithm>
#include <android/log.h>
#include <cstring>
#include <unistd.h>
#define VK_USE_PLATFORM_ANDROID_KHR
#include <vulkan/vulkan_android.h>

#define LOG_TAG "Emberdeck-Vulkan"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// Compiled from shaders/ by CMake
static const uint32_t kPictureVert[] = {
#include "picture.vert.inc"
};
static const uint32_t kPictureFrag[] = {
#include "picture.frag.inc"
};
static const uint32_t kGlowSampleFrag[] = {
#include "glow_sample.frag.inc"
};
static const uint32_t kGlowFrag[] = {
#include "glow.frag.inc"
};

/** What shaders/picture.frag calls Look. */
struct Look {
    float texSize[2];
    float native[2];
    float cells[2];
    int32_t mode;
};

static constexpr uint32_t kGlowW = 32;
static constexpr uint32_t kGlowH = 18;

static bool ok(VkResult result, const char *what) {
    if (result == VK_SUCCESS) return true;
    LOGE("%s failed: %d", what, result);
    return false;
}

bool VulkanRenderer::works(VkResult result, const char *what) {
    if (result == VK_SUCCESS) return true;
    if (result == VK_ERROR_DEVICE_LOST && !lost_) {
        lost_ = true;
        LOGE("The graphics chip gave up in %s, after %llu frames. Last frame %ux%u, %s", what,
             static_cast<unsigned long long>(framesShown_), frameWidth_, frameHeight_, core_.view ? "drawn by the core" : "drawn on the processor");
    } else {
        LOGE("%s failed: %d", what, result);
    }
    return false;
}

VulkanRenderer::~VulkanRenderer() {
    VulkanRenderer::destroy();
}

/* ---- Setting up ---- */

bool VulkanRenderer::init() {
    destroy();
    if (createInstance(nullptr) && createDevice() && createFixedParts()) return true;
    destroy();
    return false;
}

bool VulkanRenderer::createInstance(const VkApplicationInfo *wanted) {
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.pApplicationName = "Emberdeck";
    app.apiVersion = VK_API_VERSION_1_0;
    const char *instanceExtensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
    VkInstanceCreateInfo instanceInfo{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    instanceInfo.pApplicationInfo = wanted ? wanted : &app;
    instanceInfo.enabledExtensionCount = 2;
    instanceInfo.ppEnabledExtensionNames = instanceExtensions;
    if (!ok(vkCreateInstance(&instanceInfo, nullptr, &instance_), "vkCreateInstance")) return false;

    uint32_t count = 0;
    vkEnumeratePhysicalDevices(instance_, &count, nullptr);
    std::vector<VkPhysicalDevice> gpus(count);
    vkEnumeratePhysicalDevices(instance_, &count, gpus.data());
    for (VkPhysicalDevice gpu : gpus) {
        uint32_t families = 0;
        vkGetPhysicalDeviceQueueFamilyProperties(gpu, &families, nullptr);
        std::vector<VkQueueFamilyProperties> properties(families);
        vkGetPhysicalDeviceQueueFamilyProperties(gpu, &families, properties.data());
        for (uint32_t i = 0; i < families && !gpu_; ++i) {
            if (!(properties[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) continue;
            gpu_ = gpu;
            queueFamily_ = i;
        }
    }
    if (!gpu_) {
        LOGE("No graphics chip for Vulkan");
        return false;
    }
    VkPhysicalDeviceProperties about;
    vkGetPhysicalDeviceProperties(gpu_, &about);
    LOGI("Vulkan renderer on %s (%u.%u)", about.deviceName, VK_VERSION_MAJOR(about.apiVersion), VK_VERSION_MINOR(about.apiVersion));
    return true;
}

static const char *const kDeviceExtensions[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};

bool VulkanRenderer::createDevice() {
    const float priority = 1.0f;
    VkDeviceQueueCreateInfo queueInfo{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    queueInfo.queueFamilyIndex = queueFamily_;
    queueInfo.queueCount = 1;
    queueInfo.pQueuePriorities = &priority;
    VkDeviceCreateInfo deviceInfo{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    deviceInfo.queueCreateInfoCount = 1;
    deviceInfo.pQueueCreateInfos = &queueInfo;
    deviceInfo.enabledExtensionCount = 1;
    deviceInfo.ppEnabledExtensionNames = kDeviceExtensions;
    if (!ok(vkCreateDevice(gpu_, &deviceInfo, nullptr, &device_), "vkCreateDevice")) return false;
    vkGetDeviceQueue(device_, queueFamily_, 0, &queue_);
    return true;
}

bool VulkanRenderer::createDeviceByCore() {
    const VkPhysicalDeviceFeatures nothingSpecial{};
    const char *extensions[] = {kDeviceExtensions[0]};
    retro_vulkan_context made{};
    // Dolphin asks a surface what it can do, but never draws on it. The window's own can only be made once.
    ANativeWindow *unseen = nullptr;
    if (AImageReader_new(64, 64, AIMAGE_FORMAT_RGBA_8888, 2, &unseen_) == AMEDIA_OK && AImageReader_getWindow(unseen_, &unseen) == AMEDIA_OK) {
        VkAndroidSurfaceCreateInfoKHR surfaceInfo{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
        surfaceInfo.window = unseen;
        ok(vkCreateAndroidSurfaceKHR(instance_, &surfaceInfo, nullptr, &unseenSurface_), "A surface for the core");
    }
    if (!negotiation_->create_device(&made, instance_, gpu_, unseenSurface_, vkGetInstanceProcAddr, extensions, 1, nullptr, 0, &nothingSpecial) || !made.device) {
        LOGE("The core couldn't create its device");
        return false;
    }
    gpu_ = made.gpu;
    device_ = made.device;
    queue_ = made.queue;
    queueFamily_ = made.queue_family_index;
    return true;
}

bool VulkanRenderer::createFixedParts() {
    VkCommandPoolCreateInfo poolInfo{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    poolInfo.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    poolInfo.queueFamilyIndex = queueFamily_;
    if (!ok(vkCreateCommandPool(device_, &poolInfo, nullptr, &pool_), "vkCreateCommandPool")) return false;

    for (Frame &frame : frames_) {
        VkCommandBufferAllocateInfo commandInfo{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        commandInfo.commandPool = pool_;
        commandInfo.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        commandInfo.commandBufferCount = 1;
        VkFenceCreateInfo fenceInfo{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        fenceInfo.flags = VK_FENCE_CREATE_SIGNALED_BIT;
        if (!ok(vkAllocateCommandBuffers(device_, &commandInfo, &frame.commands), "vkAllocateCommandBuffers") ||
            !ok(vkCreateFence(device_, &fenceInfo, nullptr, &frame.done), "vkCreateFence")) return false;
    }
    const VkSemaphoreCreateInfo semaphoreInfo{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    for (Output *output : {&phone_, &tv_}) {
        for (VkSemaphore &acquired : output->acquired) {
            if (!ok(vkCreateSemaphore(device_, &semaphoreInfo, nullptr, &acquired), "vkCreateSemaphore")) return false;
        }
    }

    VkSamplerCreateInfo samplerInfo{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
    samplerInfo.magFilter = VK_FILTER_LINEAR; // the shader makes the edges sharp
    samplerInfo.minFilter = VK_FILTER_LINEAR;
    samplerInfo.addressModeU = samplerInfo.addressModeV = samplerInfo.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    if (!ok(vkCreateSampler(device_, &samplerInfo, nullptr, &sampler_), "vkCreateSampler")) return false;

    VkDescriptorSetLayoutBinding binding{};
    binding.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    binding.descriptorCount = 1;
    binding.stageFlags = VK_SHADER_STAGE_FRAGMENT_BIT;
    VkDescriptorSetLayoutCreateInfo setInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
    setInfo.bindingCount = 1;
    setInfo.pBindings = &binding;
    if (!ok(vkCreateDescriptorSetLayout(device_, &setInfo, nullptr, &setLayout_), "vkCreateDescriptorSetLayout")) return false;

    const VkDescriptorPoolSize poolSize{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, kFrames + 1};
    VkDescriptorPoolCreateInfo setPoolInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    setPoolInfo.maxSets = kFrames + 1; // and the glow
    setPoolInfo.poolSizeCount = 1;
    setPoolInfo.pPoolSizes = &poolSize;
    if (!ok(vkCreateDescriptorPool(device_, &setPoolInfo, nullptr, &setPool_), "vkCreateDescriptorPool")) return false;
    for (VkDescriptorSet *set : {&frames_[0].set, &frames_[1].set, &glowSet_}) {
        VkDescriptorSetAllocateInfo allocateInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        allocateInfo.descriptorPool = setPool_;
        allocateInfo.descriptorSetCount = 1;
        allocateInfo.pSetLayouts = &setLayout_;
        if (!ok(vkAllocateDescriptorSets(device_, &allocateInfo, set), "vkAllocateDescriptorSets")) return false;
    }

    const VkPushConstantRange look{VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(Look)};
    VkPipelineLayoutCreateInfo layoutInfo{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    layoutInfo.setLayoutCount = 1;
    layoutInfo.pSetLayouts = &setLayout_;
    layoutInfo.pushConstantRangeCount = 1;
    layoutInfo.pPushConstantRanges = &look;
    return ok(vkCreatePipelineLayout(device_, &layoutInfo, nullptr, &pipelineLayout_), "vkCreatePipelineLayout") && createGlow();
}

/** A tiny picture that the glow around the game's is spread from. */
bool VulkanRenderer::createGlow() {
    if (!createImage(kGlowW, kGlowH, VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT, glow_)) return false;
    describe(glowSet_, glow_.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

    VkAttachmentDescription color{};
    color.format = VK_FORMAT_R8G8B8A8_UNORM;
    color.samples = VK_SAMPLE_COUNT_1_BIT;
    color.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD; // each frame only adds a little
    color.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    color.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    color.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    color.initialLayout = color.finalLayout = VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    VkSubpassDependency around[2]{};
    around[0].srcSubpass = VK_SUBPASS_EXTERNAL;
    around[0].srcStageMask = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    around[0].srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    around[0].dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    around[0].dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    around[1].dstSubpass = VK_SUBPASS_EXTERNAL;
    around[1].srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    around[1].srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    around[1].dstStageMask = VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT;
    around[1].dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
    if (!createRenderPass(color, around, 2, glowPass_)) return false;

    VkFramebufferCreateInfo bufferInfo{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
    bufferInfo.renderPass = glowPass_;
    bufferInfo.attachmentCount = 1;
    bufferInfo.pAttachments = &glow_.view;
    bufferInfo.width = kGlowW;
    bufferInfo.height = kGlowH;
    bufferInfo.layers = 1;
    if (!ok(vkCreateFramebuffer(device_, &bufferInfo, nullptr, &glowBuffer_), "vkCreateFramebuffer")) return false;
    glowSamplePipeline_ = createPipeline(kGlowSampleFrag, sizeof(kGlowSampleFrag), glowPass_, true);
    return glowSamplePipeline_;
}

bool VulkanRenderer::createRenderPass(const VkAttachmentDescription &color, const VkSubpassDependency *dependencies, uint32_t count, VkRenderPass &pass) {
    const VkAttachmentReference reference{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription subpass{};
    subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1;
    subpass.pColorAttachments = &reference;
    VkRenderPassCreateInfo info{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    info.attachmentCount = 1;
    info.pAttachments = &color;
    info.subpassCount = 1;
    info.pSubpasses = &subpass;
    info.dependencyCount = count;
    info.pDependencies = dependencies;
    return ok(vkCreateRenderPass(device_, &info, nullptr, &pass), "vkCreateRenderPass");
}

VkShaderModule VulkanRenderer::shader(const uint32_t *code, size_t size) {
    VkShaderModuleCreateInfo info{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    info.codeSize = size;
    info.pCode = code;
    VkShaderModule module = VK_NULL_HANDLE;
    ok(vkCreateShaderModule(device_, &info, nullptr, &module), "vkCreateShaderModule");
    return module;
}

/** They depend on the format of the surface, which hardly ever changes. */
bool VulkanRenderer::createPipelines(VkFormat format) {
    if (pipeline_ && glowPipeline_ && format == pipelineFormat_) return true;
    destroySwapchain(tv_); // made for the old ones
    vkDestroyPipeline(device_, pipeline_, nullptr);
    vkDestroyPipeline(device_, glowPipeline_, nullptr);
    vkDestroyRenderPass(device_, renderPass_, nullptr);
    pipeline_ = VK_NULL_HANDLE;
    glowPipeline_ = VK_NULL_HANDLE;
    renderPass_ = VK_NULL_HANDLE;
    pipelineFormat_ = format;

    VkAttachmentDescription color{};
    color.format = format;
    color.samples = VK_SAMPLE_COUNT_1_BIT;
    color.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
    color.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
    color.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    color.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
    color.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    color.finalLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    // Not before the screen has let go of the image
    VkSubpassDependency dependency{};
    dependency.srcSubpass = VK_SUBPASS_EXTERNAL;
    dependency.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dependency.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dependency.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    if (!createRenderPass(color, &dependency, 1, renderPass_)) return false;
    pipeline_ = createPipeline(kPictureFrag, sizeof(kPictureFrag), renderPass_, false);
    glowPipeline_ = createPipeline(kGlowFrag, sizeof(kGlowFrag), renderPass_, false);
    return pipeline_ && glowPipeline_;
}

/** Fills the viewport with what the fragment shader in [code] makes of the picture. */
VkPipeline VulkanRenderer::createPipeline(const uint32_t *code, size_t size, VkRenderPass pass, bool blend) {
    const VkShaderModule vert = shader(kPictureVert, sizeof(kPictureVert));
    const VkShaderModule frag = shader(code, size);
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType = stages[1].sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
    stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
    stages[0].module = vert;
    stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
    stages[1].module = frag;
    stages[0].pName = stages[1].pName = "main";
    const VkPipelineVertexInputStateCreateInfo vertices{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    assembly.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkPipelineViewportStateCreateInfo viewport{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    viewport.viewportCount = 1;
    viewport.scissorCount = 1;
    VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    raster.polygonMode = VK_POLYGON_MODE_FILL;
    raster.cullMode = VK_CULL_MODE_NONE;
    raster.lineWidth = 1.0f;
    VkPipelineMultisampleStateCreateInfo samples{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    samples.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState mixing{};
    mixing.blendEnable = blend;
    mixing.srcColorBlendFactor = mixing.srcAlphaBlendFactor = VK_BLEND_FACTOR_SRC_ALPHA;
    mixing.dstColorBlendFactor = mixing.dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
    mixing.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo blending{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    blending.attachmentCount = 1;
    blending.pAttachments = &mixing;
    const VkDynamicState changing[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo dynamic{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
    dynamic.dynamicStateCount = 2;
    dynamic.pDynamicStates = changing;
    VkGraphicsPipelineCreateInfo info{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    info.stageCount = 2;
    info.pStages = stages;
    info.pVertexInputState = &vertices;
    info.pInputAssemblyState = &assembly;
    info.pViewportState = &viewport;
    info.pRasterizationState = &raster;
    info.pMultisampleState = &samples;
    info.pColorBlendState = &blending;
    info.pDynamicState = &dynamic;
    info.layout = pipelineLayout_;
    info.renderPass = pass;
    VkPipeline pipeline = VK_NULL_HANDLE;
    if (vert && frag) ok(vkCreateGraphicsPipelines(device_, VK_NULL_HANDLE, 1, &info, nullptr, &pipeline), "vkCreateGraphicsPipelines");
    vkDestroyShaderModule(device_, vert, nullptr);
    vkDestroyShaderModule(device_, frag, nullptr);
    return pipeline;
}

void VulkanRenderer::destroy() {
    close(tv_);
    close(phone_);
    if (device_) {
        waitIdle();
        destroyTexture();
        for (Frame &frame : frames_) {
            destroyBuffer(frame.upload);
            vkDestroyFence(device_, frame.done, nullptr);
            frame = {};
        }
        for (Output *output : {&phone_, &tv_}) {
            for (VkSemaphore &acquired : output->acquired) {
                vkDestroySemaphore(device_, acquired, nullptr);
                acquired = VK_NULL_HANDLE;
            }
        }
        vkDestroyPipeline(device_, glowSamplePipeline_, nullptr);
        vkDestroyFramebuffer(device_, glowBuffer_, nullptr);
        vkDestroyRenderPass(device_, glowPass_, nullptr);
        destroyImage(glow_);
        vkDestroyPipeline(device_, glowPipeline_, nullptr);
        vkDestroyPipeline(device_, pipeline_, nullptr);
        vkDestroyRenderPass(device_, renderPass_, nullptr);
        vkDestroyPipelineLayout(device_, pipelineLayout_, nullptr);
        vkDestroyDescriptorPool(device_, setPool_, nullptr);
        vkDestroyDescriptorSetLayout(device_, setLayout_, nullptr);
        vkDestroySampler(device_, sampler_, nullptr);
        vkDestroyCommandPool(device_, pool_, nullptr);
        vkDestroyDevice(device_, nullptr);
    }
    if (unseenSurface_) vkDestroySurfaceKHR(instance_, unseenSurface_, nullptr);
    if (unseen_) AImageReader_delete(unseen_);
    unseenSurface_ = VK_NULL_HANDLE;
    unseen_ = nullptr;
    if (instance_) vkDestroyInstance(instance_, nullptr);
    pipeline_ = glowPipeline_ = glowSamplePipeline_ = VK_NULL_HANDLE;
    renderPass_ = glowPass_ = VK_NULL_HANDLE;
    glowBuffer_ = VK_NULL_HANDLE;
    glowSet_ = VK_NULL_HANDLE;
    glowCleared_ = false;
    lost_ = false;
    framesShown_ = 0;
    pipelineLayout_ = VK_NULL_HANDLE;
    pipelineFormat_ = VK_FORMAT_UNDEFINED;
    setPool_ = VK_NULL_HANDLE;
    setLayout_ = VK_NULL_HANDLE;
    sampler_ = VK_NULL_HANDLE;
    pool_ = VK_NULL_HANDLE;
    queue_ = VK_NULL_HANDLE;
    device_ = VK_NULL_HANDLE;
    gpu_ = VK_NULL_HANDLE;
    instance_ = VK_NULL_HANDLE;
    nextFrame_ = 0;
    hasFrame_ = false;
    pixelsNew_ = false;
    deviceByCore_ = false;
    interface_ = {};
    offered_ = core_ = {};
}

/* ---- Windows ---- */

bool VulkanRenderer::setWindow(ANativeWindow *window) {
    if (!window) {
        close(phone_);
        return true;
    }
    return open(phone_, window);
}

void VulkanRenderer::setTvWindow(ANativeWindow *window, int width, int height) {
    close(tv_);
    if (!window) return;
    tv_.width = std::max(1, width);
    tv_.height = std::max(1, height);
    if (!open(tv_, window)) close(tv_);
}

void VulkanRenderer::close(Output &output) {
    destroySwapchain(output);
    if (output.surface) vkDestroySurfaceKHR(instance_, output.surface, nullptr);
    output.surface = VK_NULL_HANDLE;
    if (output.window) ANativeWindow_release(output.window);
    output.window = nullptr;
}

bool VulkanRenderer::open(Output &output, ANativeWindow *window) {
    close(output);
    output.window = window;
    if (!device_) return false;

    VkAndroidSurfaceCreateInfoKHR info{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    info.window = window;
    if (!ok(vkCreateAndroidSurfaceKHR(instance_, &info, nullptr, &output.surface), "vkCreateAndroidSurfaceKHR")) return false;
    VkBool32 possible = VK_FALSE;
    vkGetPhysicalDeviceSurfaceSupportKHR(gpu_, queueFamily_, output.surface, &possible);
    if (!possible) LOGE("The graphics chip can't draw to this window");
    return possible;
}

bool VulkanRenderer::createSwapchain(Output &output) {
    const bool tv = &output == &tv_;
    destroySwapchain(output);
    output.outdated = false;
    output.madeForWidth = output.width;
    output.madeForHeight = output.height;

    VkSurfaceCapabilitiesKHR can;
    if (!ok(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu_, output.surface, &can), "Asking for the surface's capabilities")) return false;
    uint32_t count = 0;
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, output.surface, &count, nullptr);
    std::vector<VkSurfaceFormatKHR> formats(count);
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, output.surface, &count, formats.data());
    if (formats.empty()) return false;
    // Not an sRGB one: colors go to the screen as the core made them, like with OpenGL
    VkSurfaceFormatKHR format = formats[0];
    for (const VkSurfaceFormatKHR &f : formats) {
        if (tv ? f.format == pipelineFormat_ : f.format == VK_FORMAT_R8G8B8A8_UNORM || f.format == VK_FORMAT_B8G8R8A8_UNORM) {
            format = f;
            break;
        }
    }
    if (tv) {
        if (format.format != pipelineFormat_) {
            LOGE("The TV has no pictures in the phone's format %d", pipelineFormat_);
            return false;
        }
    } else if (!createPipelines(format.format)) {
        return false;
    }

    output.extent = can.currentExtent;
    if (output.extent.width == UINT32_MAX) {
        output.extent.width = std::clamp(static_cast<uint32_t>(output.width), can.minImageExtent.width, can.maxImageExtent.width);
        output.extent.height = std::clamp(static_cast<uint32_t>(output.height), can.minImageExtent.height, can.maxImageExtent.height);
    }
    if (output.extent.width == 0 || output.extent.height == 0) return false;

    // Waits for the screen, which every device can. The phone's sets the pace, so the TV must not.
    VkPresentModeKHR mode = VK_PRESENT_MODE_FIFO_KHR;
    if (tv) {
        vkGetPhysicalDeviceSurfacePresentModesKHR(gpu_, output.surface, &count, nullptr);
        std::vector<VkPresentModeKHR> modes(count);
        vkGetPhysicalDeviceSurfacePresentModesKHR(gpu_, output.surface, &count, modes.data());
        if (std::find(modes.begin(), modes.end(), VK_PRESENT_MODE_MAILBOX_KHR) != modes.end()) mode = VK_PRESENT_MODE_MAILBOX_KHR;
    }

    VkSwapchainCreateInfoKHR info{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
    info.surface = output.surface;
    info.minImageCount = can.minImageCount + 1;
    if (can.maxImageCount > 0) info.minImageCount = std::min(info.minImageCount, can.maxImageCount);
    info.imageFormat = format.format;
    info.imageColorSpace = format.colorSpace;
    info.imageExtent = output.extent;
    info.imageArrayLayers = 1;
    info.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
    info.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    // Android turns the picture when the phone is held sideways
    info.preTransform = (can.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : can.currentTransform;
    info.compositeAlpha = (can.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) ? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
                                                                                            : VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    info.presentMode = mode;
    info.clipped = VK_TRUE;
    if (!ok(vkCreateSwapchainKHR(device_, &info, nullptr, &output.swapchain), "vkCreateSwapchainKHR")) return false;

    vkGetSwapchainImagesKHR(device_, output.swapchain, &count, nullptr);
    std::vector<VkImage> images(count);
    vkGetSwapchainImagesKHR(device_, output.swapchain, &count, images.data());
    output.targets.resize(count);
    for (uint32_t i = 0; i < count; ++i) {
        Target &target = output.targets[i];
        target.image = images[i];
        VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        viewInfo.image = target.image;
        viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
        viewInfo.format = format.format;
        viewInfo.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        if (!ok(vkCreateImageView(device_, &viewInfo, nullptr, &target.view), "vkCreateImageView")) return false;
        VkFramebufferCreateInfo bufferInfo{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
        bufferInfo.renderPass = renderPass_;
        bufferInfo.attachmentCount = 1;
        bufferInfo.pAttachments = &target.view;
        bufferInfo.width = output.extent.width;
        bufferInfo.height = output.extent.height;
        bufferInfo.layers = 1;
        const VkSemaphoreCreateInfo semaphoreInfo{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        if (!ok(vkCreateFramebuffer(device_, &bufferInfo, nullptr, &target.framebuffer), "vkCreateFramebuffer") ||
            !ok(vkCreateSemaphore(device_, &semaphoreInfo, nullptr, &target.drawn), "vkCreateSemaphore")) return false;
    }
    LOGI("Swapchain%s: %ux%u, %u images", tv ? " for the TV" : "", output.extent.width, output.extent.height, count);
    return true;
}

void VulkanRenderer::destroySwapchain(Output &output) {
    if (!device_ || (!output.swapchain && output.targets.empty())) return;
    waitIdle();
    for (Target &target : output.targets) {
        vkDestroyFramebuffer(device_, target.framebuffer, nullptr);
        vkDestroyImageView(device_, target.view, nullptr);
        vkDestroySemaphore(device_, target.drawn, nullptr);
    }
    output.targets.clear();
    if (output.swapchain) vkDestroySwapchainKHR(device_, output.swapchain, nullptr);
    output.swapchain = VK_NULL_HANDLE;
}

/* ---- Memory ---- */

bool VulkanRenderer::allocate(const VkMemoryRequirements &needs, VkMemoryPropertyFlags wanted, VkMemoryPropertyFlags better, VkDeviceMemory &memory) {
    VkPhysicalDeviceMemoryProperties has;
    vkGetPhysicalDeviceMemoryProperties(gpu_, &has);
    for (const VkMemoryPropertyFlags flags : {wanted | better, wanted}) {
        for (uint32_t i = 0; i < has.memoryTypeCount; ++i) {
            if (!(needs.memoryTypeBits & (1u << i)) || (has.memoryTypes[i].propertyFlags & flags) != flags) continue;
            VkMemoryAllocateInfo info{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
            info.allocationSize = needs.size;
            info.memoryTypeIndex = i;
            return ok(vkAllocateMemory(device_, &info, nullptr, &memory), "vkAllocateMemory");
        }
    }
    LOGE("No memory of the kind 0x%x", wanted);
    return false;
}

/** The frame that owns it must be done. */
bool VulkanRenderer::ensureBuffer(Buffer &buffer, VkDeviceSize size, VkBufferUsageFlags usage, VkMemoryPropertyFlags better) {
    if (buffer.size >= size) return true;
    destroyBuffer(buffer);
    VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    info.size = size;
    info.usage = usage;
    if (!ok(vkCreateBuffer(device_, &info, nullptr, &buffer.buffer), "vkCreateBuffer")) return false;
    VkMemoryRequirements needs;
    vkGetBufferMemoryRequirements(device_, buffer.buffer, &needs);
    if (!allocate(needs, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, better, buffer.memory) ||
        !ok(vkBindBufferMemory(device_, buffer.buffer, buffer.memory, 0), "vkBindBufferMemory") ||
        !ok(vkMapMemory(device_, buffer.memory, 0, VK_WHOLE_SIZE, 0, &buffer.data), "vkMapMemory")) {
        destroyBuffer(buffer);
        return false;
    }
    buffer.size = size;
    return true;
}

void VulkanRenderer::destroyBuffer(Buffer &buffer) {
    vkDestroyBuffer(device_, buffer.buffer, nullptr);
    vkFreeMemory(device_, buffer.memory, nullptr);
    buffer = {};
}

bool VulkanRenderer::createImage(unsigned width, unsigned height, VkImageUsageFlags usage, Image &image) {
    VkImageCreateInfo info{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = VK_FORMAT_R8G8B8A8_UNORM;
    info.extent = {width, height, 1};
    info.mipLevels = 1;
    info.arrayLayers = 1;
    info.samples = VK_SAMPLE_COUNT_1_BIT;
    info.tiling = VK_IMAGE_TILING_OPTIMAL;
    info.usage = usage;
    if (!ok(vkCreateImage(device_, &info, nullptr, &image.image), "vkCreateImage")) return false;
    VkMemoryRequirements needs;
    vkGetImageMemoryRequirements(device_, image.image, &needs);
    if (!allocate(needs, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0, image.memory) ||
        !ok(vkBindImageMemory(device_, image.image, image.memory, 0), "vkBindImageMemory")) return false;
    VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    viewInfo.image = image.image;
    viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewInfo.format = info.format;
    viewInfo.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    return ok(vkCreateImageView(device_, &viewInfo, nullptr, &image.view), "vkCreateImageView");
}

void VulkanRenderer::destroyImage(Image &image) {
    vkDestroyImageView(device_, image.view, nullptr);
    vkDestroyImage(device_, image.image, nullptr);
    vkFreeMemory(device_, image.memory, nullptr);
    image = {};
}

bool VulkanRenderer::ensureTexture(unsigned width, unsigned height) {
    if (texture_.view && width == textureWidth_ && height == textureHeight_) return true;
    waitIdle(); // the last frame may still be drawn from it
    destroyTexture();
    if (!createImage(width, height, VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT, texture_)) return false;
    textureWidth_ = width;
    textureHeight_ = height;
    return true;
}

void VulkanRenderer::destroyTexture() {
    destroyImage(texture_);
    textureWidth_ = textureHeight_ = 0;
    textureFilled_ = false;
}

/* ---- Cores that use Vulkan themselves ---- */

bool VulkanRenderer::acceptCore(retro_hw_render_callback &wanted, std::string &error) {
    if (wanted.context_type == RETRO_HW_CONTEXT_VULKAN) return true;
    LOGI("Core asked for context type %d, but there is only Vulkan", wanted.context_type);
    error = "This core needs OpenGL";
    return false;
}

bool VulkanRenderer::negotiate(const void *interface) {
    auto *wanted = static_cast<const retro_hw_render_context_negotiation_interface_vulkan *>(interface);
    if (wanted && (wanted->interface_type != RETRO_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE_VULKAN || !wanted->create_device)) return false;
    negotiation_ = wanted;
    return true;
}

/** Once for each game. The device from init() makes way for one that the core likes. */
bool VulkanRenderer::setupCoreTarget(unsigned, unsigned, const retro_hw_render_callback &) {
    if (negotiation_ && !deviceByCore_) {
        ANativeWindow *window = phone_.window;
        ANativeWindow *tv = tv_.window;
        for (ANativeWindow *kept : {window, tv}) {
            if (kept) ANativeWindow_acquire(kept); // destroy() gives back the reference there is
        }
        destroy();
        const VkApplicationInfo *app = negotiation_->get_application_info ? negotiation_->get_application_info() : nullptr;
        if (!createInstance(app) || !createDeviceByCore() || !createFixedParts()) {
            destroy();
            for (ANativeWindow *kept : {window, tv}) {
                if (kept) ANativeWindow_release(kept);
            }
            return false;
        }
        deviceByCore_ = true;
        if (tv) setTvWindow(tv, tv_.width, tv_.height);
        if (window && !setWindow(window)) return false;
    }
    if (!device_) return false;
    if (interface_.device != device_) describeInterface(); // not again while the core uses it
    return true;
}

void VulkanRenderer::destroyCoreTarget() {
    letGoOfCoreFrame();
    negotiation_ = nullptr; // it lies in the core, which is about to be unloaded
    deviceByCore_ = false;
}

void VulkanRenderer::describeInterface() {
    interface_ = {};
    interface_.interface_type = RETRO_HW_RENDER_INTERFACE_VULKAN;
    interface_.interface_version = RETRO_HW_RENDER_INTERFACE_VULKAN_VERSION;
    interface_.handle = this;
    interface_.instance = instance_;
    interface_.gpu = gpu_;
    interface_.device = device_;
    interface_.get_device_proc_addr = vkGetDeviceProcAddr;
    interface_.get_instance_proc_addr = vkGetInstanceProcAddr;
    interface_.queue = queue_;
    interface_.queue_index = queueFamily_;
    interface_.set_image = [](void *self, const retro_vulkan_image *image, uint32_t semaphores, const VkSemaphore *, uint32_t) {
        auto &r = *static_cast<VulkanRenderer *>(self);
        if (semaphores) LOGE("The core wants its semaphores waited for, which isn't supported");
        r.offered_ = {};
        if (image) r.offered_ = {image->create_info.image, image->create_info.format, image->image_view, image->image_layout};
    };
    interface_.get_sync_index = [](void *self) { return static_cast<uint32_t>(static_cast<VulkanRenderer *>(self)->nextFrame_); };
    interface_.get_sync_index_mask = [](void *) { return (1u << kFrames) - 1; };
    interface_.wait_sync_index = [](void *self) {
        auto &r = *static_cast<VulkanRenderer *>(self);
        ok(vkWaitForFences(r.device_, 1, &r.frames_[r.nextFrame_].done, VK_TRUE, UINT64_MAX), "Waiting for the core");
    };
    interface_.lock_queue = [](void *self) { static_cast<VulkanRenderer *>(self)->queueMutex_.lock(); };
    interface_.unlock_queue = [](void *self) { static_cast<VulkanRenderer *>(self)->queueMutex_.unlock(); };
    interface_.set_command_buffers = [](void *, uint32_t, const VkCommandBuffer *) { LOGE("The core wants its commands submitted, which isn't supported"); };
    interface_.set_signal_semaphore = [](void *, VkSemaphore) { LOGE("The core wants a semaphore signaled, which isn't supported"); };
}

void VulkanRenderer::markHwFrameReady(unsigned width, unsigned height) {
    if (!offered_.view || width == 0 || height == 0) return;
    core_ = offered_;
    frameWidth_ = width;
    frameHeight_ = height;
    hasFrame_ = true;
}

void VulkanRenderer::letGoOfCoreFrame() {
    if (!core_.view) return;
    waitIdle();
    offered_ = core_ = {};
    hasFrame_ = false;
}

void VulkanRenderer::waitIdle() {
    std::lock_guard<std::mutex> lock(queueMutex_);
    vkDeviceWaitIdle(device_);
}

/* ---- Frames ---- */

void VulkanRenderer::uploadSoftwareFrame(const void *data, unsigned width, unsigned height, size_t pitch) {
    if (!data || width == 0 || height == 0) return;
    frameWidth_ = width;
    frameHeight_ = height;
    frameToRgba(pixelFormat_, data, width, height, pitch, pixels_);
    pixelsNew_ = true;
    hasFrame_ = true;
    core_ = {};
}

bool VulkanRenderer::captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) {
    if (!hasFrame_ || lost_) return false;
    width = frameWidth_;
    height = frameHeight_;
    if (core_.view) return copyCoreImage(argb);
    rgbaToArgb(pixels_.data(), width, height, false, argb);
    return true;
}

/** Cores have to let their image be copied from. */
bool VulkanRenderer::copyCoreImage(std::vector<uint32_t> &argb) {
    const bool deep = core_.format == VK_FORMAT_A2B10G10R10_UNORM_PACK32; // ten bits for each color, as Dolphin likes
    const bool blueFirst = core_.format == VK_FORMAT_B8G8R8A8_UNORM;
    if (!core_.image || (core_.format != VK_FORMAT_R8G8B8A8_UNORM && !deep && !blueFirst)) return false;
    Buffer copy;
    if (!ensureBuffer(copy, static_cast<VkDeviceSize>(frameWidth_) * frameHeight_ * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VK_MEMORY_PROPERTY_HOST_CACHED_BIT)) return false;
    VkCommandBufferAllocateInfo commandInfo{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    commandInfo.commandPool = pool_;
    commandInfo.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    commandInfo.commandBufferCount = 1;
    VkCommandBuffer commands = VK_NULL_HANDLE;
    bool copied = ok(vkAllocateCommandBuffers(device_, &commandInfo, &commands), "vkAllocateCommandBuffers");
    if (copied) {
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        vkBeginCommandBuffer(commands, &begin);
        imageBarrier(commands, core_.image, core_.layout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
        VkBufferImageCopy all{};
        all.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        all.imageExtent = {frameWidth_, frameHeight_, 1};
        vkCmdCopyImageToBuffer(commands, core_.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, copy.buffer, 1, &all);
        imageBarrier(commands, core_.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, core_.layout);
        VkMemoryBarrier readable{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        readable.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
        readable.dstAccessMask = VK_ACCESS_HOST_READ_BIT;
        vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &readable, 0, nullptr, 0, nullptr);
        vkEndCommandBuffer(commands);
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        submit.commandBufferCount = 1;
        submit.pCommandBuffers = &commands;
        {
            std::lock_guard<std::mutex> lock(queueMutex_);
            copied = works(vkQueueSubmit(queue_, 1, &submit, VK_NULL_HANDLE), "vkQueueSubmit for a copy");
        }
        waitIdle();
        copied = copied && !lost_;
    }
    if (copied && (deep || blueFirst)) {
        auto *pixels = static_cast<uint32_t *>(copy.data);
        for (size_t i = 0; i < static_cast<size_t>(frameWidth_) * frameHeight_; ++i) {
            const uint32_t p = pixels[i];
            pixels[i] = 0xFF000000 | (deep ? (p >> 2 & 0xFF) | (p >> 12 & 0xFF) << 8 | (p >> 22 & 0xFF) << 16
                                           : (p >> 16 & 0xFF) | (p & 0xFF00) | (p & 0xFF) << 16);
        }
    }
    if (copied) rgbaToArgb(static_cast<const uint8_t *>(copy.data), frameWidth_, frameHeight_, false, argb);
    if (commands) vkFreeCommandBuffers(device_, pool_, 1, &commands);
    destroyBuffer(copy);
    return copied;
}

void VulkanRenderer::render() {
    // The screen usually sets the pace; without it this would be called over and over
    if (!show()) usleep(8000);
}

bool VulkanRenderer::acquire(Output &output) {
    if (!output.surface) return false;
    if (!output.swapchain || output.outdated || output.madeForWidth != output.width || output.madeForHeight != output.height) {
        if (!createSwapchain(output)) {
            destroySwapchain(output);
            return false;
        }
    }
    const VkResult got = vkAcquireNextImageKHR(device_, output.swapchain, UINT64_MAX, output.acquired[nextFrame_], VK_NULL_HANDLE, &output.at);
    if (got == VK_SUCCESS || got == VK_SUBOPTIMAL_KHR) return true; // suboptimal only means that Android has to turn the picture
    if (got != VK_ERROR_OUT_OF_DATE_KHR) works(got, "vkAcquireNextImageKHR");
    output.outdated = true;
    return false;
}

/** With the queue locked. */
bool VulkanRenderer::present(Output &output) {
    VkPresentInfoKHR info{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    info.waitSemaphoreCount = 1;
    info.pWaitSemaphores = &output.targets[output.at].drawn;
    info.swapchainCount = 1;
    info.pSwapchains = &output.swapchain;
    info.pImageIndices = &output.at;
    const VkResult shown = vkQueuePresentKHR(queue_, &info);
    if (shown == VK_SUCCESS || shown == VK_SUBOPTIMAL_KHR) return true;
    if (shown != VK_ERROR_OUT_OF_DATE_KHR) works(shown, "vkQueuePresentKHR");
    output.outdated = true;
    return false;
}

bool VulkanRenderer::show() {
    if (!device_ || lost_) return false;
    phone_.width = surfaceWidth_;
    phone_.height = surfaceHeight_;
    Frame &frame = frames_[nextFrame_];
    if (!works(vkWaitForFences(device_, 1, &frame.done, VK_TRUE, UINT64_MAX), "vkWaitForFences") || !acquire(phone_)) return false;
    const bool onTv = acquire(tv_);
    if (tv_.surface && !tv_.swapchain) close(tv_); // it can't be drawn on, so don't try again each time

    record(frame, onTv);
    const VkSemaphore acquired[] = {phone_.acquired[nextFrame_], tv_.acquired[nextFrame_]};
    const VkSemaphore drawn[] = {phone_.targets[phone_.at].drawn, onTv ? tv_.targets[tv_.at].drawn : VK_NULL_HANDLE};
    const VkPipelineStageFlags stages[] = {VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT};
    VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.waitSemaphoreCount = submit.signalSemaphoreCount = onTv ? 2 : 1;
    submit.pWaitSemaphores = acquired;
    submit.pWaitDstStageMask = stages;
    submit.commandBufferCount = 1;
    submit.pCommandBuffers = &frame.commands;
    submit.pSignalSemaphores = drawn;
    vkResetFences(device_, 1, &frame.done);
    std::lock_guard<std::mutex> lock(queueMutex_);
    if (!works(vkQueueSubmit(queue_, 1, &submit, frame.done), "vkQueueSubmit")) {
        lost_ = true; // the fence would never be done
        return false;
    }
    nextFrame_ = (nextFrame_ + 1) % kFrames;
    ++framesShown_;
    const bool shown = present(phone_);
    if (onTv) present(tv_);
    return shown;
}

/** Between being written or read by a copy and being read by a shader. */
void VulkanRenderer::imageBarrier(VkCommandBuffer commands, VkImage image, VkImageLayout from, VkImageLayout to) {
    const bool toCopy = to == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL || to == VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
    VkImageMemoryBarrier barrier{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    barrier.srcAccessMask = to == VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL     ? VK_ACCESS_MEMORY_WRITE_BIT
                            : from == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL ? VK_ACCESS_TRANSFER_WRITE_BIT
                                                                           : 0;
    barrier.dstAccessMask = to == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL   ? VK_ACCESS_TRANSFER_WRITE_BIT
                            : to == VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL ? VK_ACCESS_TRANSFER_READ_BIT
                                                                         : VK_ACCESS_SHADER_READ_BIT;
    barrier.oldLayout = from;
    barrier.newLayout = to;
    barrier.srcQueueFamilyIndex = barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    barrier.image = image;
    barrier.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    // The frame before may still read the image or, if it is the core's, be drawn. The copy waits for that too.
    vkCmdPipelineBarrier(commands, toCopy ? VK_PIPELINE_STAGE_ALL_GRAPHICS_BIT : VK_PIPELINE_STAGE_TRANSFER_BIT,
                         toCopy ? VK_PIPELINE_STAGE_TRANSFER_BIT : VK_PIPELINE_STAGE_ALL_GRAPHICS_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
}

void VulkanRenderer::describe(VkDescriptorSet set, VkImageView view, VkImageLayout layout) {
    const VkDescriptorImageInfo picture{sampler_, view, layout};
    VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
    write.dstSet = set;
    write.descriptorCount = 1;
    write.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    write.pImageInfo = &picture;
    vkUpdateDescriptorSets(device_, 1, &write, 0, nullptr);
}

void VulkanRenderer::record(Frame &frame, bool onTv) {
    const VkDeviceSize size = static_cast<VkDeviceSize>(frameWidth_) * frameHeight_ * 4;
    const bool upload = !core_.view && pixelsNew_ && ensureTexture(frameWidth_, frameHeight_) && ensureBuffer(frame.upload, size, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);

    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(frame.commands, &begin);
    if (upload) {
        std::memcpy(frame.upload.data, pixels_.data(), size);
        imageBarrier(frame.commands, texture_.image, textureFilled_ ? VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL : VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        VkBufferImageCopy copy{};
        copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        copy.imageExtent = {frameWidth_, frameHeight_, 1};
        vkCmdCopyBufferToImage(frame.commands, frame.upload.buffer, texture_.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);
        imageBarrier(frame.commands, texture_.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        textureFilled_ = true;
        pixelsNew_ = false;
    }
    if (core_.view) { // the core has submitted its commands before this
        VkMemoryBarrier drawn{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        drawn.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
        drawn.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
        vkCmdPipelineBarrier(frame.commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, 1, &drawn, 0, nullptr, 0, nullptr);
    }

    if (hasFrame_ && (core_.view || textureFilled_)) {
        if (core_.view) describe(frame.set, core_.view, core_.layout);
        else describe(frame.set, texture_.view, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        const PictureRect at = place(phone_.width, phone_.height, settings_.insetTop, settings_.insetBottom);
        rememberViewport(at);
        if (settings_.ambient) drawGlow(frame.commands, frame.set);
        draw(frame.commands, phone_, &at, frame.set);
        if (onTv) {
            const PictureRect alone = place(tv_.width, tv_.height, 0, 0);
            draw(frame.commands, tv_, &alone, frame.set);
        }
    } else {
        draw(frame.commands, phone_, nullptr, VK_NULL_HANDLE);
        if (onTv) draw(frame.commands, tv_, nullptr, VK_NULL_HANDLE);
    }
    if (core_.view) { // cores draw the next frame into the same image, and count on this
        vkCmdPipelineBarrier(frame.commands, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, 0, nullptr, 0, nullptr, 0, nullptr);
    }
    works(vkEndCommandBuffer(frame.commands), "vkEndCommandBuffer");
}

static void setViewport(VkCommandBuffer commands, int x, int y, int width, int height) {
    const VkViewport viewport{static_cast<float>(x), static_cast<float>(y), static_cast<float>(std::max(1, width)), static_cast<float>(std::max(1, height)), 0.0f, 1.0f};
    vkCmdSetViewport(commands, 0, 1, &viewport);
}

void VulkanRenderer::drawGlow(VkCommandBuffer commands, VkDescriptorSet picture) {
    if (!glowCleared_) {
        imageBarrier(commands, glow_.image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        const VkClearColorValue black{{0.0f, 0.0f, 0.0f, 1.0f}};
        const VkImageSubresourceRange all{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        vkCmdClearColorImage(commands, glow_.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &black, 1, &all);
        imageBarrier(commands, glow_.image, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        glowCleared_ = true;
    }
    VkRenderPassBeginInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    pass.renderPass = glowPass_;
    pass.framebuffer = glowBuffer_;
    pass.renderArea.extent = {kGlowW, kGlowH};
    vkCmdBeginRenderPass(commands, &pass, VK_SUBPASS_CONTENTS_INLINE);
    setViewport(commands, 0, 0, kGlowW, kGlowH);
    vkCmdSetScissor(commands, 0, 1, &pass.renderArea);
    vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, glowSamplePipeline_);
    vkCmdBindDescriptorSets(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout_, 0, 1, &picture, 0, nullptr);
    vkCmdDraw(commands, 4, 1, 0, 0);
    vkCmdEndRenderPass(commands);
}

/** Fills the output, with the game at [picture] if there is one yet. */
void VulkanRenderer::draw(VkCommandBuffer commands, const Output &output, const PictureRect *picture, VkDescriptorSet set) {
    VkClearValue background{};
    background.color = {{0.03f, 0.03f, 0.05f, 1.0f}};
    VkRenderPassBeginInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    pass.renderPass = renderPass_;
    pass.framebuffer = output.targets[output.at].framebuffer;
    pass.renderArea.extent = output.extent;
    pass.clearValueCount = 1;
    pass.pClearValues = &background;
    vkCmdBeginRenderPass(commands, &pass, VK_SUBPASS_CONTENTS_INLINE);
    vkCmdSetScissor(commands, 0, 1, &pass.renderArea);
    if (picture && glowCleared_ && settings_.ambient && (picture->x > 0 || picture->y > 0)) {
        setViewport(commands, 0, 0, static_cast<int>(output.extent.width), static_cast<int>(output.extent.height));
        vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, glowPipeline_);
        vkCmdBindDescriptorSets(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout_, 0, 1, &glowSet_, 0, nullptr);
        vkCmdDraw(commands, 4, 1, 0, 0);
    }
    if (picture) {
        const FilterGrid grid = filterGrid(frameWidth_, frameHeight_, settings_.pictureScale, picture->h);
        const Look look{{static_cast<float>(frameWidth_), static_cast<float>(frameHeight_)}, {grid.nativeW, grid.nativeH},
                        {grid.cellsW, grid.cellsH}, static_cast<int32_t>(settings_.shaderMode.load())};
        setViewport(commands, picture->x, picture->y, picture->w, picture->h);
        vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline_);
        vkCmdBindDescriptorSets(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout_, 0, 1, &set, 0, nullptr);
        vkCmdPushConstants(commands, pipelineLayout_, VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(look), &look);
        vkCmdDraw(commands, 4, 1, 0, 0);
    }
    vkCmdEndRenderPass(commands);
}
