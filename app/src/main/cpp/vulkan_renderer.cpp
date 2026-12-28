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

/** What shaders/picture.frag calls Look. */
struct Look {
    float texSize[2];
    int32_t smoothly;
};

static bool ok(VkResult result, const char *what) {
    if (result == VK_SUCCESS) return true;
    LOGE("%s failed: %d", what, result);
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
    // The surface can be left out: on Android every graphics queue can draw to one
    if (!negotiation_->create_device(&made, instance_, gpu_, VK_NULL_HANDLE, vkGetInstanceProcAddr, extensions, 1, nullptr, 0, &nothingSpecial) || !made.device) {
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
        const VkSemaphoreCreateInfo semaphoreInfo{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        if (!ok(vkAllocateCommandBuffers(device_, &commandInfo, &frame.commands), "vkAllocateCommandBuffers") ||
            !ok(vkCreateFence(device_, &fenceInfo, nullptr, &frame.done), "vkCreateFence") ||
            !ok(vkCreateSemaphore(device_, &semaphoreInfo, nullptr, &frame.acquired), "vkCreateSemaphore")) return false;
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

    const VkDescriptorPoolSize poolSize{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, kFrames};
    VkDescriptorPoolCreateInfo setPoolInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    setPoolInfo.maxSets = kFrames;
    setPoolInfo.poolSizeCount = 1;
    setPoolInfo.pPoolSizes = &poolSize;
    if (!ok(vkCreateDescriptorPool(device_, &setPoolInfo, nullptr, &setPool_), "vkCreateDescriptorPool")) return false;
    for (Frame &frame : frames_) {
        VkDescriptorSetAllocateInfo allocateInfo{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        allocateInfo.descriptorPool = setPool_;
        allocateInfo.descriptorSetCount = 1;
        allocateInfo.pSetLayouts = &setLayout_;
        if (!ok(vkAllocateDescriptorSets(device_, &allocateInfo, &frame.set), "vkAllocateDescriptorSets")) return false;
    }

    const VkPushConstantRange look{VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(Look)};
    VkPipelineLayoutCreateInfo layoutInfo{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    layoutInfo.setLayoutCount = 1;
    layoutInfo.pSetLayouts = &setLayout_;
    layoutInfo.pushConstantRangeCount = 1;
    layoutInfo.pPushConstantRanges = &look;
    return ok(vkCreatePipelineLayout(device_, &layoutInfo, nullptr, &pipelineLayout_), "vkCreatePipelineLayout");
}

VkShaderModule VulkanRenderer::shader(const uint32_t *code, size_t size) {
    VkShaderModuleCreateInfo info{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    info.codeSize = size;
    info.pCode = code;
    VkShaderModule module = VK_NULL_HANDLE;
    ok(vkCreateShaderModule(device_, &info, nullptr, &module), "vkCreateShaderModule");
    return module;
}

/** Both depend on the format of the surface, which hardly ever changes. */
bool VulkanRenderer::createPipeline(VkFormat format) {
    if (pipeline_ && format == pipelineFormat_) return true;
    vkDestroyPipeline(device_, pipeline_, nullptr);
    vkDestroyRenderPass(device_, renderPass_, nullptr);
    pipeline_ = VK_NULL_HANDLE;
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
    const VkAttachmentReference reference{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription subpass{};
    subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
    subpass.colorAttachmentCount = 1;
    subpass.pColorAttachments = &reference;
    // Not before the screen has let go of the image
    VkSubpassDependency dependency{};
    dependency.srcSubpass = VK_SUBPASS_EXTERNAL;
    dependency.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dependency.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dependency.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    VkRenderPassCreateInfo passInfo{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    passInfo.attachmentCount = 1;
    passInfo.pAttachments = &color;
    passInfo.subpassCount = 1;
    passInfo.pSubpasses = &subpass;
    passInfo.dependencyCount = 1;
    passInfo.pDependencies = &dependency;
    if (!ok(vkCreateRenderPass(device_, &passInfo, nullptr, &renderPass_), "vkCreateRenderPass")) return false;

    const VkShaderModule vert = shader(kPictureVert, sizeof(kPictureVert));
    const VkShaderModule frag = shader(kPictureFrag, sizeof(kPictureFrag));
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
    VkPipelineColorBlendAttachmentState opaque{};
    opaque.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT;
    VkPipelineColorBlendStateCreateInfo blend{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    blend.attachmentCount = 1;
    blend.pAttachments = &opaque;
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
    info.pColorBlendState = &blend;
    info.pDynamicState = &dynamic;
    info.layout = pipelineLayout_;
    info.renderPass = renderPass_;
    const bool made = vert && frag &&
                      ok(vkCreateGraphicsPipelines(device_, VK_NULL_HANDLE, 1, &info, nullptr, &pipeline_), "vkCreateGraphicsPipelines");
    vkDestroyShaderModule(device_, vert, nullptr);
    vkDestroyShaderModule(device_, frag, nullptr);
    return made;
}

void VulkanRenderer::destroy() {
    setWindow(nullptr);
    if (device_) {
        waitIdle();
        destroyTexture();
        for (Frame &frame : frames_) {
            destroyBuffer(frame.upload);
            vkDestroyFence(device_, frame.done, nullptr);
            vkDestroySemaphore(device_, frame.acquired, nullptr);
            frame = {};
        }
        vkDestroyPipeline(device_, pipeline_, nullptr);
        vkDestroyRenderPass(device_, renderPass_, nullptr);
        vkDestroyPipelineLayout(device_, pipelineLayout_, nullptr);
        vkDestroyDescriptorPool(device_, setPool_, nullptr);
        vkDestroyDescriptorSetLayout(device_, setLayout_, nullptr);
        vkDestroySampler(device_, sampler_, nullptr);
        vkDestroyCommandPool(device_, pool_, nullptr);
        vkDestroyDevice(device_, nullptr);
    }
    if (instance_) vkDestroyInstance(instance_, nullptr);
    pipeline_ = VK_NULL_HANDLE;
    renderPass_ = VK_NULL_HANDLE;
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
    offeredView_ = coreView_ = VK_NULL_HANDLE;
}

/* ---- The window ---- */

bool VulkanRenderer::setWindow(ANativeWindow *window) {
    destroySwapchain();
    if (surface_) vkDestroySurfaceKHR(instance_, surface_, nullptr);
    surface_ = VK_NULL_HANDLE;
    if (window_) ANativeWindow_release(window_);
    window_ = window;
    if (!window) return true;
    if (!device_) return false;

    VkAndroidSurfaceCreateInfoKHR info{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    info.window = window;
    if (!ok(vkCreateAndroidSurfaceKHR(instance_, &info, nullptr, &surface_), "vkCreateAndroidSurfaceKHR")) return false;
    VkBool32 possible = VK_FALSE;
    vkGetPhysicalDeviceSurfaceSupportKHR(gpu_, queueFamily_, surface_, &possible);
    if (!possible) LOGE("The graphics chip can't draw to this window");
    return possible;
}

bool VulkanRenderer::createSwapchain() {
    destroySwapchain();
    outdated_ = false;
    madeForWidth_ = surfaceWidth_;
    madeForHeight_ = surfaceHeight_;

    VkSurfaceCapabilitiesKHR can;
    if (!ok(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu_, surface_, &can), "Asking for the surface's capabilities")) return false;
    uint32_t count = 0;
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, surface_, &count, nullptr);
    std::vector<VkSurfaceFormatKHR> formats(count);
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, surface_, &count, formats.data());
    if (formats.empty()) return false;
    // Not an sRGB one: colors go to the screen as the core made them, like with OpenGL
    VkSurfaceFormatKHR format = formats[0];
    for (const VkSurfaceFormatKHR &f : formats) {
        if (f.format == VK_FORMAT_R8G8B8A8_UNORM || f.format == VK_FORMAT_B8G8R8A8_UNORM) {
            format = f;
            break;
        }
    }
    if (!createPipeline(format.format)) return false;

    extent_ = can.currentExtent;
    if (extent_.width == UINT32_MAX) {
        extent_.width = std::clamp(static_cast<uint32_t>(surfaceWidth_), can.minImageExtent.width, can.maxImageExtent.width);
        extent_.height = std::clamp(static_cast<uint32_t>(surfaceHeight_), can.minImageExtent.height, can.maxImageExtent.height);
    }
    if (extent_.width == 0 || extent_.height == 0) return false;

    VkSwapchainCreateInfoKHR info{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
    info.surface = surface_;
    info.minImageCount = can.minImageCount + 1;
    if (can.maxImageCount > 0) info.minImageCount = std::min(info.minImageCount, can.maxImageCount);
    info.imageFormat = format.format;
    info.imageColorSpace = format.colorSpace;
    info.imageExtent = extent_;
    info.imageArrayLayers = 1;
    info.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
    info.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    // Android turns the picture when the phone is held sideways
    info.preTransform = (can.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : can.currentTransform;
    info.compositeAlpha = (can.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) ? VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR
                                                                                            : VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    info.presentMode = VK_PRESENT_MODE_FIFO_KHR; // waits for the screen; every device has it
    info.clipped = VK_TRUE;
    if (!ok(vkCreateSwapchainKHR(device_, &info, nullptr, &swapchain_), "vkCreateSwapchainKHR")) return false;

    vkGetSwapchainImagesKHR(device_, swapchain_, &count, nullptr);
    std::vector<VkImage> images(count);
    vkGetSwapchainImagesKHR(device_, swapchain_, &count, images.data());
    targets_.resize(count);
    for (uint32_t i = 0; i < count; ++i) {
        Target &target = targets_[i];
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
        bufferInfo.width = extent_.width;
        bufferInfo.height = extent_.height;
        bufferInfo.layers = 1;
        const VkSemaphoreCreateInfo semaphoreInfo{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        if (!ok(vkCreateFramebuffer(device_, &bufferInfo, nullptr, &target.framebuffer), "vkCreateFramebuffer") ||
            !ok(vkCreateSemaphore(device_, &semaphoreInfo, nullptr, &target.drawn), "vkCreateSemaphore")) return false;
    }
    LOGI("Swapchain: %ux%u, %u images", extent_.width, extent_.height, count);
    return true;
}

void VulkanRenderer::destroySwapchain() {
    if (!device_) return;
    waitIdle();
    for (Target &target : targets_) {
        vkDestroyFramebuffer(device_, target.framebuffer, nullptr);
        vkDestroyImageView(device_, target.view, nullptr);
        vkDestroySemaphore(device_, target.drawn, nullptr);
    }
    targets_.clear();
    if (swapchain_) vkDestroySwapchainKHR(device_, swapchain_, nullptr);
    swapchain_ = VK_NULL_HANDLE;
}

/* ---- Memory ---- */

bool VulkanRenderer::allocate(const VkMemoryRequirements &needs, VkMemoryPropertyFlags wanted, VkDeviceMemory &memory) {
    VkPhysicalDeviceMemoryProperties has;
    vkGetPhysicalDeviceMemoryProperties(gpu_, &has);
    for (uint32_t i = 0; i < has.memoryTypeCount; ++i) {
        if (!(needs.memoryTypeBits & (1u << i)) || (has.memoryTypes[i].propertyFlags & wanted) != wanted) continue;
        VkMemoryAllocateInfo info{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        info.allocationSize = needs.size;
        info.memoryTypeIndex = i;
        return ok(vkAllocateMemory(device_, &info, nullptr, &memory), "vkAllocateMemory");
    }
    LOGE("No memory of the kind 0x%x", wanted);
    return false;
}

/** The frame that owns it must be done. */
bool VulkanRenderer::ensureBuffer(Buffer &buffer, VkDeviceSize size) {
    if (buffer.size >= size) return true;
    destroyBuffer(buffer);
    VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    info.size = size;
    info.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
    if (!ok(vkCreateBuffer(device_, &info, nullptr, &buffer.buffer), "vkCreateBuffer")) return false;
    VkMemoryRequirements needs;
    vkGetBufferMemoryRequirements(device_, buffer.buffer, &needs);
    if (!allocate(needs, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, buffer.memory) ||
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

bool VulkanRenderer::ensureTexture(unsigned width, unsigned height) {
    if (textureView_ && width == textureWidth_ && height == textureHeight_) return true;
    waitIdle(); // the last frame may still be drawn from it
    destroyTexture();
    VkImageCreateInfo info{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    info.imageType = VK_IMAGE_TYPE_2D;
    info.format = VK_FORMAT_R8G8B8A8_UNORM;
    info.extent = {width, height, 1};
    info.mipLevels = 1;
    info.arrayLayers = 1;
    info.samples = VK_SAMPLE_COUNT_1_BIT;
    info.tiling = VK_IMAGE_TILING_OPTIMAL;
    info.usage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT;
    if (!ok(vkCreateImage(device_, &info, nullptr, &texture_), "vkCreateImage")) return false;
    VkMemoryRequirements needs;
    vkGetImageMemoryRequirements(device_, texture_, &needs);
    if (!allocate(needs, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, textureMemory_) ||
        !ok(vkBindImageMemory(device_, texture_, textureMemory_, 0), "vkBindImageMemory")) return false;
    VkImageViewCreateInfo viewInfo{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    viewInfo.image = texture_;
    viewInfo.viewType = VK_IMAGE_VIEW_TYPE_2D;
    viewInfo.format = info.format;
    viewInfo.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    if (!ok(vkCreateImageView(device_, &viewInfo, nullptr, &textureView_), "vkCreateImageView")) return false;
    textureWidth_ = width;
    textureHeight_ = height;
    return true;
}

void VulkanRenderer::destroyTexture() {
    vkDestroyImageView(device_, textureView_, nullptr);
    vkDestroyImage(device_, texture_, nullptr);
    vkFreeMemory(device_, textureMemory_, nullptr);
    textureView_ = VK_NULL_HANDLE;
    texture_ = VK_NULL_HANDLE;
    textureMemory_ = VK_NULL_HANDLE;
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
        ANativeWindow *window = window_;
        if (window) ANativeWindow_acquire(window); // destroy() gives back the reference there is
        destroy();
        const VkApplicationInfo *app = negotiation_->get_application_info ? negotiation_->get_application_info() : nullptr;
        if (!createInstance(app) || !createDeviceByCore() || !createFixedParts()) {
            destroy();
            if (window) ANativeWindow_release(window);
            return false;
        }
        deviceByCore_ = true;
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
        r.offeredView_ = image ? image->image_view : VK_NULL_HANDLE;
        r.offeredLayout_ = image ? image->image_layout : VK_IMAGE_LAYOUT_UNDEFINED;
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
    if (!offeredView_ || width == 0 || height == 0) return;
    coreView_ = offeredView_;
    coreLayout_ = offeredLayout_;
    frameWidth_ = width;
    frameHeight_ = height;
    hasFrame_ = true;
}

void VulkanRenderer::letGoOfCoreFrame() {
    if (!coreView_) return;
    waitIdle();
    offeredView_ = coreView_ = VK_NULL_HANDLE;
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
    coreView_ = VK_NULL_HANDLE;
}

bool VulkanRenderer::captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) {
    if (!hasFrame_ || coreView_) return false;
    width = frameWidth_;
    height = frameHeight_;
    rgbaToArgb(pixels_.data(), width, height, false, argb);
    return true;
}

void VulkanRenderer::render() {
    // The screen usually sets the pace; without it this would be called over and over
    if (!show()) usleep(8000);
}

bool VulkanRenderer::show() {
    if (!device_ || !surface_) return false;
    if (!swapchain_ || outdated_ || madeForWidth_ != surfaceWidth_ || madeForHeight_ != surfaceHeight_) {
        if (!createSwapchain()) {
            destroySwapchain();
            return false;
        }
    }

    Frame &frame = frames_[nextFrame_];
    if (!ok(vkWaitForFences(device_, 1, &frame.done, VK_TRUE, UINT64_MAX), "vkWaitForFences")) return false;
    uint32_t at = 0;
    const VkResult got = vkAcquireNextImageKHR(device_, swapchain_, UINT64_MAX, frame.acquired, VK_NULL_HANDLE, &at);
    if (got != VK_SUCCESS && got != VK_SUBOPTIMAL_KHR) { // suboptimal only means that Android has to turn the picture
        if (got != VK_ERROR_OUT_OF_DATE_KHR) LOGE("vkAcquireNextImageKHR failed: %d", got);
        outdated_ = true;
        return false;
    }

    record(frame, targets_[at]);
    const VkPipelineStageFlags stage = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.waitSemaphoreCount = 1;
    submit.pWaitSemaphores = &frame.acquired;
    submit.pWaitDstStageMask = &stage;
    submit.commandBufferCount = 1;
    submit.pCommandBuffers = &frame.commands;
    submit.signalSemaphoreCount = 1;
    submit.pSignalSemaphores = &targets_[at].drawn;
    vkResetFences(device_, 1, &frame.done);
    std::lock_guard<std::mutex> lock(queueMutex_);
    if (!ok(vkQueueSubmit(queue_, 1, &submit, frame.done), "vkQueueSubmit")) return false;
    nextFrame_ = (nextFrame_ + 1) % kFrames;

    VkPresentInfoKHR present{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    present.waitSemaphoreCount = 1;
    present.pWaitSemaphores = &targets_[at].drawn;
    present.swapchainCount = 1;
    present.pSwapchains = &swapchain_;
    present.pImageIndices = &at;
    const VkResult shown = vkQueuePresentKHR(queue_, &present);
    if (shown != VK_SUCCESS && shown != VK_SUBOPTIMAL_KHR) {
        if (shown != VK_ERROR_OUT_OF_DATE_KHR) LOGE("vkQueuePresentKHR failed: %d", shown);
        outdated_ = true;
        return false;
    }
    return true;
}

/** Between being written by a copy and being read by the shader. */
void VulkanRenderer::imageBarrier(VkCommandBuffer commands, VkImageLayout from, VkImageLayout to) {
    const bool toCopy = to == VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    VkImageMemoryBarrier barrier{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    barrier.srcAccessMask = toCopy ? 0 : VK_ACCESS_TRANSFER_WRITE_BIT;
    barrier.dstAccessMask = toCopy ? VK_ACCESS_TRANSFER_WRITE_BIT : VK_ACCESS_SHADER_READ_BIT;
    barrier.oldLayout = from;
    barrier.newLayout = to;
    barrier.srcQueueFamilyIndex = barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    barrier.image = texture_;
    barrier.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    // The frame before may still read the texture, and the copy waits for that too
    vkCmdPipelineBarrier(commands, toCopy ? VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT : VK_PIPELINE_STAGE_TRANSFER_BIT,
                         toCopy ? VK_PIPELINE_STAGE_TRANSFER_BIT : VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
}

void VulkanRenderer::record(Frame &frame, const Target &target) {
    const VkDeviceSize size = static_cast<VkDeviceSize>(frameWidth_) * frameHeight_ * 4;
    const bool upload = !coreView_ && pixelsNew_ && ensureTexture(frameWidth_, frameHeight_) && ensureBuffer(frame.upload, size);

    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(frame.commands, &begin);
    if (upload) {
        std::memcpy(frame.upload.data, pixels_.data(), size);
        imageBarrier(frame.commands, textureFilled_ ? VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL : VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        VkBufferImageCopy copy{};
        copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        copy.imageExtent = {frameWidth_, frameHeight_, 1};
        vkCmdCopyBufferToImage(frame.commands, frame.upload.buffer, texture_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);
        imageBarrier(frame.commands, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        textureFilled_ = true;
        pixelsNew_ = false;
    }
    const bool draw = hasFrame_ && (coreView_ || textureFilled_);
    if (coreView_) { // the core has submitted its commands before this
        VkMemoryBarrier drawn{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        drawn.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
        drawn.dstAccessMask = VK_ACCESS_SHADER_READ_BIT;
        vkCmdPipelineBarrier(frame.commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, 1, &drawn, 0, nullptr, 0, nullptr);
    }
    if (draw) {
        const VkDescriptorImageInfo picture{sampler_, coreView_ ? coreView_ : textureView_,
                                            coreView_ ? coreLayout_ : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
        write.dstSet = frame.set;
        write.descriptorCount = 1;
        write.descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        write.pImageInfo = &picture;
        vkUpdateDescriptorSets(device_, 1, &write, 0, nullptr);
    }

    VkClearValue background{};
    background.color = {{0.03f, 0.03f, 0.05f, 1.0f}};
    VkRenderPassBeginInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
    pass.renderPass = renderPass_;
    pass.framebuffer = target.framebuffer;
    pass.renderArea.extent = extent_;
    pass.clearValueCount = 1;
    pass.pClearValues = &background;
    vkCmdBeginRenderPass(frame.commands, &pass, VK_SUBPASS_CONTENTS_INLINE);
    if (draw) {
        const PictureRect at = place(settings_.insetTop, settings_.insetBottom);
        rememberViewport(at);
        const VkViewport viewport{static_cast<float>(at.x), static_cast<float>(at.y), static_cast<float>(std::max(1, at.w)),
                                  static_cast<float>(std::max(1, at.h)), 0.0f, 1.0f};
        const VkRect2D everything{{0, 0}, extent_};
        const Look look{{static_cast<float>(frameWidth_), static_cast<float>(frameHeight_)},
                        settings_.shaderMode == ShaderMode::LINEAR ? 1 : 0};
        vkCmdBindPipeline(frame.commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline_);
        vkCmdBindDescriptorSets(frame.commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipelineLayout_, 0, 1, &frame.set, 0, nullptr);
        vkCmdPushConstants(frame.commands, pipelineLayout_, VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(look), &look);
        vkCmdSetViewport(frame.commands, 0, 1, &viewport);
        vkCmdSetScissor(frame.commands, 0, 1, &everything);
        vkCmdDraw(frame.commands, 4, 1, 0, 0);
    }
    vkCmdEndRenderPass(frame.commands);
    if (coreView_) { // cores draw the next frame into the same image, and count on this
        vkCmdPipelineBarrier(frame.commands, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, 0, 0, nullptr, 0, nullptr, 0, nullptr);
    }
    ok(vkEndCommandBuffer(frame.commands), "vkEndCommandBuffer");
}
