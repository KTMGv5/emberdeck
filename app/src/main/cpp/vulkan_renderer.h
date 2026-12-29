#ifndef VULKAN_RENDERER_H
#define VULKAN_RENDERER_H

#include "libretro_vulkan.h"
#include "renderer.h"
#include <android/native_window.h>
#include <media/NdkImageReader.h>
#include <mutex>
#include <vector>
#include <vulkan/vulkan.h>

/**
 * Draws with Vulkan 1.0 straight to a window, at the pace of the screen. Shows frames that were
 * drawn on the processor, and those of cores that use Vulkan themselves.
 */
class VulkanRenderer final : public Renderer {
public:
    using Renderer::Renderer;
    ~VulkanRenderer() override;

    bool init() override;
    void destroy() override;
    /** Takes over the reference to [window]. With null, nothing uses the old one any more on return. */
    bool setWindow(ANativeWindow *window);
    /** The same for a TV, which shows only the picture. Needs a window on the phone too. */
    void setTvWindow(ANativeWindow *window, int width, int height);

    void uploadSoftwareFrame(const void *data, unsigned width, unsigned height, size_t pitch) override;
    void markHwFrameReady(unsigned width, unsigned height) override;
    void render() override;
    void renderAlone(int, int) override {} // render() draws on the TV too
    bool captureFrame(std::vector<uint32_t> &argb, unsigned &width, unsigned &height) override;

    retro_hw_context_type preferredContext() const override { return RETRO_HW_CONTEXT_VULKAN; }
    bool acceptCore(retro_hw_render_callback &wanted, std::string &error) override;
    bool setupCoreTarget(unsigned, unsigned, const retro_hw_render_callback &) override;
    void destroyCoreTarget() override;
    bool negotiate(const void *interface) override;
    const void *coreInterface() const override { return device_ ? &interface_ : nullptr; }
    void letGoOfCoreFrame() override;
    bool lost() const override { return lost_; }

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
    /** A window to draw on. */
    struct Output {
        ANativeWindow *window = nullptr;
        VkSurfaceKHR surface = VK_NULL_HANDLE;
        VkSwapchainKHR swapchain = VK_NULL_HANDLE;
        std::vector<Target> targets;
        VkSemaphore acquired[kFrames]{};
        VkExtent2D extent{};
        int width = 1;
        int height = 1;
        /** The size when the swapchain was made. */
        int madeForWidth = 0;
        int madeForHeight = 0;
        bool outdated = false;
        uint32_t at = 0; // the target to draw on now
    };
    struct Image {
        VkImage image = VK_NULL_HANDLE;
        VkDeviceMemory memory = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
    };

    bool createInstance(const VkApplicationInfo *wanted);
    bool createDevice();
    /** The core makes the device, as only it knows which features it needs. */
    bool createDeviceByCore();
    void describeInterface();
    void waitIdle();
    bool createFixedParts();
    bool createGlow();
    bool createRenderPass(const VkAttachmentDescription &color, const VkSubpassDependency *dependencies, uint32_t count, VkRenderPass &pass);
    /** For the format of the phone's window. */
    bool createPipelines(VkFormat format);
    VkPipeline createPipeline(const uint32_t *code, size_t size, VkRenderPass pass, bool blend);
    bool open(Output &output, ANativeWindow *window);
    void close(Output &output);
    bool createSwapchain(Output &output);
    void destroySwapchain(Output &output);
    /** Gets the next target. False if there is none, and the output can't be drawn on this time. */
    bool acquire(Output &output);
    bool present(Output &output);
    /** Whether the call worked. Notices when the graphics chip has given up. */
    bool works(VkResult result, const char *what);
    bool ensureTexture(unsigned width, unsigned height);
    void destroyTexture();
    bool createImage(unsigned width, unsigned height, VkImageUsageFlags usage, Image &image);
    void destroyImage(Image &image);
    bool ensureBuffer(Buffer &buffer, VkDeviceSize size, VkBufferUsageFlags usage, VkMemoryPropertyFlags better = 0);
    void destroyBuffer(Buffer &buffer);
    /** [better]: what the memory should also be, if there is any like that. */
    bool allocate(const VkMemoryRequirements &needs, VkMemoryPropertyFlags wanted, VkMemoryPropertyFlags better, VkDeviceMemory &memory);
    VkShaderModule shader(const uint32_t *code, size_t size);
    void describe(VkDescriptorSet set, VkImageView view, VkImageLayout layout);
    void record(Frame &frame, bool onTv);
    void drawGlow(VkCommandBuffer commands, VkDescriptorSet picture);
    void draw(VkCommandBuffer commands, const Output &output, const PictureRect *picture, VkDescriptorSet set);
    bool copyCoreImage(std::vector<uint32_t> &argb);
    /** False if nothing was shown, so nothing waited for the screen either. */
    bool show();
    static void imageBarrier(VkCommandBuffer commands, VkImage image, VkImageLayout from, VkImageLayout to);

    VkInstance instance_ = VK_NULL_HANDLE;
    VkPhysicalDevice gpu_ = VK_NULL_HANDLE;
    VkDevice device_ = VK_NULL_HANDLE;
    VkQueue queue_ = VK_NULL_HANDLE;
    uint32_t queueFamily_ = 0;
    /** Cores submit from threads of their own. */
    std::mutex queueMutex_;
    AImageReader *unseen_ = nullptr;
    VkSurfaceKHR unseenSurface_ = VK_NULL_HANDLE;
    VkCommandPool pool_ = VK_NULL_HANDLE;
    Frame frames_[kFrames];
    size_t nextFrame_ = 0;

    Output phone_;
    Output tv_;
    bool lost_ = false;
    uint64_t framesShown_ = 0;

    VkFormat pipelineFormat_ = VK_FORMAT_UNDEFINED;
    VkRenderPass renderPass_ = VK_NULL_HANDLE;
    VkPipeline pipeline_ = VK_NULL_HANDLE;
    VkPipeline glowPipeline_ = VK_NULL_HANDLE;
    VkRenderPass glowPass_ = VK_NULL_HANDLE;
    VkPipeline glowSamplePipeline_ = VK_NULL_HANDLE;
    VkFramebuffer glowBuffer_ = VK_NULL_HANDLE;
    VkDescriptorSet glowSet_ = VK_NULL_HANDLE;
    Image glow_;
    bool glowCleared_ = false;
    VkPipelineLayout pipelineLayout_ = VK_NULL_HANDLE;
    VkDescriptorSetLayout setLayout_ = VK_NULL_HANDLE;
    VkDescriptorPool setPool_ = VK_NULL_HANDLE;
    VkSampler sampler_ = VK_NULL_HANDLE;

    Image texture_;
    unsigned textureWidth_ = 0;
    unsigned textureHeight_ = 0;
    bool textureFilled_ = false;
    std::vector<uint8_t> pixels_;
    bool pixelsNew_ = false;

    const retro_hw_render_context_negotiation_interface_vulkan *negotiation_ = nullptr;
    retro_hw_render_interface_vulkan interface_{};
    bool deviceByCore_ = false;
    /** What the core handed over, then what it has said to be a new frame. */
    struct CoreImage {
        VkImage image = VK_NULL_HANDLE;
        VkFormat format = VK_FORMAT_UNDEFINED;
        VkImageView view = VK_NULL_HANDLE;
        VkImageLayout layout = VK_IMAGE_LAYOUT_UNDEFINED;
    };
    CoreImage offered_;
    CoreImage core_;
};

#endif
