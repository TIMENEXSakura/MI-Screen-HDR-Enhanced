// Included inside the Vulkan implementation namespace. All objects live until device idle.
class HdrPass {
    VkDevice d{};
    VkDescriptorSetLayout descriptors{};
    VkDescriptorPool pool{};
    VkSampler sampler{};
    VkPipelineLayout layout{};
    VkRenderPass pass{};
    VkPipeline pipeline{};
    VkShaderModule vs{},fs{};
    VkExtent2D size{};
    std::vector<VkImageView> views;
    std::vector<VkFramebuffer> targets;
    struct Params {float crop[4]; float hs; int32_t source; int32_t hlg;};
    VkImageView view(VkImage image,VkFormat format) {
        VkImageViewCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        ci.image=image; ci.viewType=VK_IMAGE_VIEW_TYPE_2D; ci.format=format;
        ci.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
        VkImageView v{};
        check(vkCreateImageView(d,&ci,nullptr,&v),"HDR image view");
        views.push_back(v);
        return v;
    }
    VkShaderModule shader(const uint32_t* code,size_t bytes) {
        VkShaderModuleCreateInfo ci{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        ci.pCode=code; ci.codeSize=bytes;
        VkShaderModule s{};
        check(vkCreateShaderModule(d,&ci,nullptr,&s),"HDR shader");return s;
    }
public:
    void init(VkDevice device,VkFormat format,VkExtent2D extent,const std::vector<VkImage>& images) {
        d=device;size=extent;
        VkSamplerCreateInfo si{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
        si.addressModeU=si.addressModeV=si.addressModeW=VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        check(vkCreateSampler(d,&si,nullptr,&sampler),"HDR sampler");
        VkDescriptorSetLayoutBinding binding{0,VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER,1,VK_SHADER_STAGE_FRAGMENT_BIT,&sampler};
        VkDescriptorSetLayoutCreateInfo di{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
        di.bindingCount=1;di.pBindings=&binding;
        check(vkCreateDescriptorSetLayout(d,&di,nullptr,&descriptors),"HDR descriptor layout");
        VkDescriptorPoolSize poolSize{binding.descriptorType,16};
        VkDescriptorPoolCreateInfo pi{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
        pi.maxSets=16;pi.poolSizeCount=1;pi.pPoolSizes=&poolSize;
        check(vkCreateDescriptorPool(d,&pi,nullptr,&pool),"HDR descriptor pool");
        VkPushConstantRange range{VK_SHADER_STAGE_FRAGMENT_BIT,0,sizeof(Params)};
        VkPipelineLayoutCreateInfo li{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
        li.setLayoutCount=1;li.pSetLayouts=&descriptors;li.pushConstantRangeCount=1;li.pPushConstantRanges=&range;
        check(vkCreatePipelineLayout(d,&li,nullptr,&layout),"HDR pipeline layout");
        VkAttachmentDescription color{};color.format=format;color.samples=VK_SAMPLE_COUNT_1_BIT;
        color.loadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE;color.storeOp=VK_ATTACHMENT_STORE_OP_STORE;
        color.stencilLoadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE;color.stencilStoreOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
        color.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED;color.finalLayout=VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        VkAttachmentReference ref{0,VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
        VkSubpassDescription sub{};sub.pipelineBindPoint=VK_PIPELINE_BIND_POINT_GRAPHICS;sub.colorAttachmentCount=1;sub.pColorAttachments=&ref;
        VkSubpassDependency wait{VK_SUBPASS_EXTERNAL,0,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,0,VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,0};
        VkRenderPassCreateInfo ri{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
        ri.attachmentCount=1;ri.pAttachments=&color;ri.subpassCount=1;ri.pSubpasses=&sub;ri.dependencyCount=1;ri.pDependencies=&wait;
        check(vkCreateRenderPass(d,&ri,nullptr,&pass),"HDR render pass");
        for(auto image:images){
            auto target=view(image,format);
            VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
            fi.renderPass=pass;fi.attachmentCount=1;fi.pAttachments=&target;fi.width=size.width;fi.height=size.height;fi.layers=1;
            VkFramebuffer fb{};check(vkCreateFramebuffer(d,&fi,nullptr,&fb),"HDR framebuffer");targets.push_back(fb);
        }
        static const uint32_t vert[]=
#include "hdr.vert.inc"
        ;
        static const uint32_t frag[]=
#include "hdr.frag.inc"
        ;
        vs=shader(vert,sizeof(vert));fs=shader(frag,sizeof(frag));
        VkPipelineShaderStageCreateInfo stages[]={
            {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_VERTEX_BIT,vs,"main",nullptr},
            {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_FRAGMENT_BIT,fs,"main",nullptr}};
        VkPipelineVertexInputStateCreateInfo vi{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
        VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
        ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
        VkViewport viewport{0,0,float(size.width),float(size.height),0,1};VkRect2D scissor{{0,0},size};
        VkPipelineViewportStateCreateInfo vp{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
        vp.viewportCount=vp.scissorCount=1;vp.pViewports=&viewport;vp.pScissors=&scissor;
        VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};raster.lineWidth=1;
        VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
        VkPipelineColorBlendAttachmentState attachment{};attachment.colorWriteMask=0xf;
        VkPipelineColorBlendStateCreateInfo blend{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};blend.attachmentCount=1;blend.pAttachments=&attachment;
        VkGraphicsPipelineCreateInfo gi{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
        gi.stageCount=2;gi.pStages=stages;gi.pVertexInputState=&vi;gi.pInputAssemblyState=&ia;gi.pViewportState=&vp;
        gi.pRasterizationState=&raster;gi.pMultisampleState=&ms;gi.pColorBlendState=&blend;gi.layout=layout;gi.renderPass=pass;
        check(vkCreateGraphicsPipelines(d,VK_NULL_HANDLE,1,&gi,nullptr,&pipeline),"HDR graphics pipeline");
    }
    VkDescriptorSet bind(VkImage image,VkFormat format){
        VkDescriptorSetAllocateInfo ai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        ai.descriptorPool=pool;ai.descriptorSetCount=1;ai.pSetLayouts=&descriptors;
        VkDescriptorSet set{};check(vkAllocateDescriptorSets(d,&ai,&set),"HDR descriptor");
        VkDescriptorImageInfo info{sampler,view(image,format),VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL};
        VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
        write.dstSet=set;write.descriptorCount=1;write.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;write.pImageInfo=&info;
        vkUpdateDescriptorSets(d,1,&write,0,nullptr);return set;
    }
    void draw(VkCommandBuffer cmd,uint32_t index,VkDescriptorSet set,AHardwareBuffer* buffer,AImageCropRect crop,float hs,int src,bool hlg){
        AHardwareBuffer_Desc desc{};AHardwareBuffer_describe(buffer,&desc);
        Params p{{float(crop.left)/desc.width,float(crop.top)/desc.height,
            float(crop.right-crop.left)/desc.width/size.width,float(crop.bottom-crop.top)/desc.height/size.height},hs,src,hlg?1:0};
        VkRenderPassBeginInfo begin{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
        begin.renderPass=pass;begin.framebuffer=targets[index];begin.renderArea.extent=size;
        vkCmdBeginRenderPass(cmd,&begin,VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_GRAPHICS,pipeline);
        vkCmdBindDescriptorSets(cmd,VK_PIPELINE_BIND_POINT_GRAPHICS,layout,0,1,&set,0,nullptr);
        vkCmdPushConstants(cmd,layout,VK_SHADER_STAGE_FRAGMENT_BIT,0,sizeof(p),&p);
        vkCmdDraw(cmd,3,1,0,0);vkCmdEndRenderPass(cmd);
    }
    void destroy(){
        if(!d)return;
        vkDestroyPipeline(d,pipeline,nullptr);vkDestroyShaderModule(d,vs,nullptr);vkDestroyShaderModule(d,fs,nullptr);
        for(auto fb:targets)vkDestroyFramebuffer(d,fb,nullptr);
        vkDestroyRenderPass(d,pass,nullptr);vkDestroyPipelineLayout(d,layout,nullptr);
        vkDestroyDescriptorPool(d,pool,nullptr);vkDestroyDescriptorSetLayout(d,descriptors,nullptr);
        vkDestroySampler(d,sampler,nullptr);for(auto v:views)vkDestroyImageView(d,v,nullptr);
    }
};
