#include "tnn_api.h"
#include <chrono>
#ifdef __ANDROID__
#include <android/log.h>
#endif

// Helper functions
std::string loadFile(std::string path) {
    std::ifstream file(path, std::ios::binary);
    if (file.is_open()) {
        file.seekg(0, file.end);
        int size      = file.tellg();
        char* content = new char[size];
        file.seekg(0, file.beg);
        file.read(content, size);
        std::string fileContent;
        fileContent.assign(content, size);
        delete[] content;
        file.close();
        return fileContent;
    } else {
        return "";
    }
}

bool TNNAPI::check_status(){
    if (status != tnn::TNN_OK) {
        LOGE("model init failed %d \n", (int)status);
        return false;
    }
    return true;
}

bool TNNAPI::init(std::string model_path, tnn::DeviceType device_type, tnn::DeviceType io_device_type){
    std::string proto_content = loadFile(model_path + ".tnnproto");
    std::string model_content = loadFile(model_path + ".tnnmodel");

    this->io_dt = io_device_type;
    model_config.params = {proto_content, model_content};
    net = std::make_shared<tnn::TNN>();
    net->Init(model_config);
    
    network_config.device_type = device_type;
    network_config.precision = tnn::Precision::PRECISION_LOW;
    net_instance = net->CreateInst(network_config, status);

    return check_status();
}

void TNNAPI::forward(std::map<std::string, void*> input_container){
    const auto profile0 = std::chrono::steady_clock::now();
    std::shared_ptr<tnn::Mat> mat;
    for(auto it = input_container.begin(); it != input_container.end(); ++it){
        mat = std::make_shared<tnn::Mat>(io_dt, tnn::MatType::NCHW_FLOAT, input_shapes[it->first], it->second);
        net_instance->SetInputMat(mat, preprocessing_param, it->first);
    }
    const auto profile1 = std::chrono::steady_clock::now();
    net_instance->Forward();
    const auto profile2 = std::chrono::steady_clock::now();

    for(auto it = output_shapes.begin(); it != output_shapes.end(); ++it){
        mat = std::make_shared<tnn::Mat>(io_dt, tnn::MatType::NCHW_FLOAT, it->second);
        net_instance->GetOutputMat(mat, preprocessing_param, it->first, io_dt);
        output_mats[it->first] = mat;
    }
    const auto profile3 = std::chrono::steady_clock::now();
    static auto profile_start = profile0;
    static double input_ms = 0, forward_ms = 0, output_ms = 0;
    static unsigned count = 0;
    input_ms += std::chrono::duration<double, std::milli>(profile1-profile0).count();
    forward_ms += std::chrono::duration<double, std::milli>(profile2-profile1).count();
    output_ms += std::chrono::duration<double, std::milli>(profile3-profile2).count();
    ++count;
    if (std::chrono::duration<double>(profile3-profile_start).count() >= 5.0) {
#ifdef __ANDROID__
        __android_log_print(ANDROID_LOG_INFO, "PrexPilotTNN",
            "host API input=%.2f forward=%.2f output=%.2f ms n=%u",
            input_ms/count, forward_ms/count, output_ms/count, count);
#endif
        input_ms = forward_ms = output_ms = 0;
        count = 0;
        profile_start = profile3;
    }
}

float* TNNAPI::get_output(std::string name){
    return reinterpret_cast<float*>(output_mats[name]->GetData());
}

void TNNAPI::create_input(std::string name, std::vector<int> shape){
    input_shapes.insert(std::pair<std::string, tnn::DimsVector>(name, shape));
}

void TNNAPI::create_output(std::string name, std::vector<int> shape){
    output_shapes.insert(std::pair<std::string, tnn::DimsVector>(name, shape));
    double elements = 1;
    for(int i:shape)
        elements *= i;
    output_elements[name] = elements;
}
