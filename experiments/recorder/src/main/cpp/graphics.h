#pragma once
#include <android/native_window.h>
#include <android/hardware_buffer.h>
#include <media/NdkImage.h>
#include <memory>
#include <stdexcept>
#include <string>
using ImagePtr = std::unique_ptr<AImage, decltype(&AImage_delete)>;
inline ImagePtr imagePtr(AImage* p = nullptr) { return ImagePtr(p, AImage_delete); }
inline void require(bool ok, const std::string& message) { if (!ok) throw std::runtime_error(message); }
#include <android/data_space.h>
inline int colorSource(AImage* image) {
    int32_t space=0;
    if(AImage_getDataSpace(image,&space)!=AMEDIA_OK)return 0;
    constexpr int transferMask=31<<22;
    const auto transfer=space&transferMask;
    if(transfer==(ADATASPACE_BT2020_PQ&transferMask))return 1;
    if(transfer==(ADATASPACE_BT2020_HLG&transferMask))return 2;
    if(space==ADATASPACE_SCRGB_LINEAR)return 3;
    if(space==ADATASPACE_DISPLAY_P3)return 4;
    return 0;
}
class Renderer {
public:
    float hs=0;
    bool hlg=false;
    std::string description;
    virtual ~Renderer() = default;
    virtual void init(ANativeWindow*, int, int) = 0;
    virtual void render(ImagePtr, int64_t) = 0;
    virtual void finish() = 0;
};
std::unique_ptr<Renderer> makeGles();
std::unique_ptr<Renderer> makeVulkan();
