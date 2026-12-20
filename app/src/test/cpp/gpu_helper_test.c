#include <assert.h>
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <vulkan/vulkan.h>

// Exercise the real probe with Vulkan loader responses that a real device can
// return. No production test switches or fake libraries are packaged in the APK.
extern jint Java_com_winlator_core_GPUHelper_queryApiVersion(JNIEnv *, jclass);
static int scenario, destroyed, properties_read, enumeration_calls;

static VkResult create_instance(const VkInstanceCreateInfo *info,
                               const VkAllocationCallbacks *allocator, VkInstance *instance) {
    (void)allocator;
    assert(info->pApplicationInfo != NULL);
    assert(info->pApplicationInfo->apiVersion == VK_API_VERSION_1_3);
    *instance = (VkInstance)(uintptr_t)1;
    return VK_SUCCESS;
}

static VkResult enumerate(VkInstance instance, uint32_t *count, VkPhysicalDevice *devices) {
    assert(instance != VK_NULL_HANDLE);
    ++enumeration_calls;
    if (!devices) { *count = scenario == 0 ? 0 : 1; return VK_SUCCESS; }
    // Device disappears between the count query and the second enumeration.
    if (scenario == 1) { *count = 0; return VK_SUCCESS; }
    *count = 1;
    devices[0] = scenario == 2 ? VK_NULL_HANDLE : (VkPhysicalDevice)(uintptr_t)2;
    return scenario == 4 ? VK_INCOMPLETE : VK_SUCCESS;
}

static void properties(VkPhysicalDevice device, VkPhysicalDeviceProperties *output) {
    assert(device != VK_NULL_HANDLE);
    ++properties_read;
    memset(output, 0, sizeof(*output));
    output->apiVersion = VK_API_VERSION_1_3;
    strcpy(output->deviceName, "test Vulkan device");
}

static void destroy(VkInstance instance, const VkAllocationCallbacks *allocator) {
    (void)allocator;
    assert(instance != VK_NULL_HANDLE);
    ++destroyed;
}

static VkResult version(uint32_t *api) { *api = VK_API_VERSION_1_3; return VK_SUCCESS; }
static PFN_vkVoidFunction proc(VkInstance instance, const char *name) {
    (void)instance;
    if (!strcmp(name, "vkEnumerateInstanceVersion")) return (PFN_vkVoidFunction)version;
    if (!strcmp(name, "vkEnumeratePhysicalDevices")) return (PFN_vkVoidFunction)enumerate;
    if (!strcmp(name, "vkGetPhysicalDeviceProperties")) return (PFN_vkVoidFunction)properties;
    if (!strcmp(name, "vkDestroyInstance")) return (PFN_vkVoidFunction)destroy;
    return NULL;
}
void *__wrap_dlopen(const char *name, int flags) {
    (void)flags;
    assert(!strcmp(name, "libvulkan.so"));
    return (void *)(uintptr_t)3;
}
void *__wrap_dlsym(void *handle, const char *name) {
    (void)handle;
    if (!strcmp(name, "vkCreateInstance")) return (void *)create_instance;
    if (!strcmp(name, "vkGetInstanceProcAddr")) return (void *)proc;
    return NULL;
}
int __wrap_dlclose(void *handle) { (void)handle; return 0; }

int main(void) {
    for (scenario = 0; scenario < 5; ++scenario) {
        destroyed = properties_read = enumeration_calls = 0;
        jint result = Java_com_winlator_core_GPUHelper_queryApiVersion(NULL, NULL);
        assert(result == (scenario < 3 ? 0 : VK_API_VERSION_1_3));
        assert(properties_read == (scenario < 3 ? 0 : 1));
        assert(destroyed == 1);
        assert(enumeration_calls == (scenario == 0 ? 1 : 2));
    }
    puts("PASS: zero devices, disappearing device, null device, valid device, incomplete enumeration");
    return 0;
}
