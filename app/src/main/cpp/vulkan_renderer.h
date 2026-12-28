#ifndef VULKAN_RENDERER_H
#define VULKAN_RENDERER_H

#include "libretro_vulkan.h"
#include "renderer.h"
#include <android/native_window.h>
#include <mutex>
#include <vector>
#include <vulkan/vulkan.h>

/**
 * Draws with Vulkan 1.0 straight to a window, at the pace of the screen. Shows frames that were
 * drawn on the processor, and those of cores that use Vulkan themselves. No filters, glow,
 * screenshots of the latter or TV so far.
 */
class VulkanRenderer final : public Renderer {
public:
    using Renderer::Renderer;
    ~VulkanRenderer() override;

    bool init() override;
    void destroy() override;
    /** Takes over the reference to [window]. With null, nothing uses the old one any more on return. */
    bool setWindow(ANativeWindow *window);

    void uploadSoftwareFrame(const void *data, unsigned width, unsigned height, size_t pitch) override;
    void markHwFrameReady(unsigned width, unsigned height) override;
    void render() override;
    void renderAlone(int, int) override {}
    bool captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) override;

    retro_hw_context_type preferredContext() const override { return RETRO_HW_CONTEXT_VULKAN; }
    bool acceptCore(retro_hw_render_callback &wanted, std::string &error) override;
    bool setupCoreTarget(unsigned, unsigned, const retro_hw_render_callback &) override;
    void destroyCoreTarget() override;
    bool negotiate(const void *interface) override;
    const void *coreInterface() const override { return device_ ? &interface_ : nullptr; }
    void letGoOfCoreFrame() override;

protected:
    void enterCore() override {}
    void leaveCore() override {}

private:
    struct Buffer {
        VkBuffer buffer = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        void *data = nullptr;
        VkDeviceSize size = 0;
    };
    /** What one frame needs while the graphics chip still works on it. */
    struct Frame {
        VkCommandBuffer commands = VK_NULL_HANDLE;
        VkFence done = VK_NULL_HANDLE;
        VkSemaphore acquired = VK_NULL_HANDLE;
        VkDescriptorSet set = VK_NULL_HANDLE;
        Buffer upload;
    };
    struct Target {
        VkImage image = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
        VkFramebuffer framebuffer = VK_NULL_HANDLE;
        VkSemaphore drawn = VK_NULL_HANDLE;
    };
    static constexpr size_t kFrames = 2;

    bool createInstance(const VkApplicationInfo *wanted);
    bool createDevice();
    /** The core makes the device, as only it knows which features it needs. */
    bool createDeviceByCore();
    void describeInterface();
    void waitIdle();
    bool createFixedParts();
    bool createPipeline(VkFormat format);
    bool createSwapchain();
    void destroySwapchain();
    bool ensureTexture(unsigned width, unsigned height);
    void destroyTexture();
    bool ensureBuffer(Buffer &buffer, VkDeviceSize size);
    void destroyBuffer(Buffer &buffer);
    bool allocate(const VkMemoryRequirements &needs, VkMemoryPropertyFlags wanted, VkDeviceMemory &memory);
    VkShaderModule shader(const uint32_t *code, size_t size);
    void record(Frame &frame, const Target &target);
    /** False if nothing was shown, so nothing waited for the screen either. */
    bool show();
    void imageBarrier(VkCommandBuffer commands, VkImageLayout from, VkImageLayout to);

    VkInstance instance_ = VK_NULL_HANDLE;
    VkPhysicalDevice gpu_ = VK_NULL_HANDLE;
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;
    uint32_t queueFamily_ = 0;
    /** Cores submit from threads of their own. */
    std::mutex queueMutex_;
    VkCommandPool pool_ = VK_NULL_HANDLE;
    Frame frames_[kFrames];
    size_t nextFrame_ = 0;

    ANativeWindow *window_ = nullptr;
    VkSurfaceKHR surface_ = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain_ = VK_NULL_HANDLE;
    std::vector<Target> targets_;
    VkExtent2D extent_{};
    /** The surface's size when the swapchain was made. */
    int madeForWidth_ = 0;
    int madeForHeight_ = 0;
    bool outdated_ = false;

    VkFormat pipelineFormat_ = VK_FORMAT_UNDEFINED;
    VkRenderPass renderPass_ = VK_NULL_HANDLE;
    VkPipeline pipeline_ = VK_NULL_HANDLE;
    VkPipelineLayout pipelineLayout_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout setLayout_ = VK_NULL_HANDLE;
    VkDescriptorPool setPool_ = VK_NULL_HANDLE;
    VkSampler sampler_ = VK_NULL_HANDLE;

    VkImage texture_ = VK_NULL_HANDLE;
    VkDeviceMemory textureMemory_ = VK_NULL_HANDLE;
    VkImageView textureView_ = VK_NULL_HANDLE;
    unsigned textureWidth_ = 0;
    unsigned textureHeight_ = 0;
    bool textureFilled_ = false;
    std::vector<uint8_t> pixels_;
    bool pixelsNew_ = false;

    const retro_hw_render_context_negotiation_interface_vulkan *negotiation_ = nullptr;
    retro_hw_render_interface_vulkan interface_{};
    bool deviceByCore_ = false;
    /** What the core handed over, then what it has said to be a new frame. */
    VkImageView offeredView_ = VK_NULL_HANDLE;
    VkImageLayout offeredLayout_ = VK_IMAGE_LAYOUT_UNDEFINED;
    VkImageView coreView_ = VK_NULL_HANDLE;
    VkImageLayout coreLayout_ = VK_IMAGE_LAYOUT_UNDEFINED;
};

#endif
