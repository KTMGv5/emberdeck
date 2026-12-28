#ifndef VULKAN_RENDERER_H
#define VULKAN_RENDERER_H

#include "renderer.h"
#include <android/native_window.h>
#include <vector>
#include <vulkan/vulkan.h>

/**
 * Draws with Vulkan 1.0 straight to a window, at the pace of the screen. So far it only shows
 * frames that were drawn on the processor, and without filters, glow or a TV.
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
    void markHwFrameReady(unsigned, unsigned) override {}
    void render() override;
    void renderAlone(int, int) override {}
    bool captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) override;

    retro_hw_context_type preferredContext() const override { return RETRO_HW_CONTEXT_NONE; }
    bool acceptCore(retro_hw_render_callback &wanted, std::string &error) override;
    bool setupCoreTarget(unsigned, unsigned, const retro_hw_render_callback &) override { return false; }
    void destroyCoreTarget() override {}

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
        Buffer upload;
    };
    struct Target {
        VkImage image = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
        VkFramebuffer framebuffer = VK_NULL_HANDLE;
        VkSemaphore drawn = VK_NULL_HANDLE;
    };
    static constexpr size_t kFrames = 2;

    bool createDevice();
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
    VkDescriptorSet set_ = VK_NULL_HANDLE;
    VkSampler sampler_ = VK_NULL_HANDLE;

    VkImage texture_ = VK_NULL_HANDLE;
    VkDeviceMemory textureMemory_ = VK_NULL_HANDLE;
    VkImageView textureView_ = VK_NULL_HANDLE;
    unsigned textureWidth_ = 0;
    unsigned textureHeight_ = 0;
    bool textureFilled_ = false;
    std::vector<uint8_t> pixels_;
    bool pixelsNew_ = false;
};

#endif
