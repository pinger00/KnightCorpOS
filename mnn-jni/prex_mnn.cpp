#include <unistd.h>
#include <vector>
#include <cstring>
#include <memory>
// Puente mínimo Java <-> MNN para los modelos de openpilot 0.11.1 en PrexPilot (visión y política).
// Entradas float con nombre, una salida float. GPU OpenCL con precisión «normal» (medido:
// visión 42 ms y ~4 cm frente a FP32; FP16 puro no vale) o CPU.
#include <jni.h>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <time.h>
#include <android/log.h>
#include <memory>
#include <MNN/Interpreter.hpp>
#include <MNN/Tensor.hpp>

namespace {
struct Net {
    std::shared_ptr<MNN::Interpreter> interp;
    MNN::Session* session = nullptr;
    double tIn = 0, tRun = 0, tOut = 0; int n = 0;   // timing: upload, compute, download (ms)
    double tLaunch = 0, tWait = 0, tRead = 0;           // C4 breakdown of tRun: runSession, explicit wait, copy to host
    double cLaunch = 0, cRead = 0;                      // CPU time of this thread in runSession and in the read (ms)
    int gpuMode = 4;                                    // OpenCL tuning|memory flags (MNNForwardType.h)
    MNN::Session* ref = nullptr;                        // equivalence check: same model with the default mode 4
    double maxDiff = 0; long long diffCount = 0, compared = 0; int eqN = 0;
    bool gpu = false;
    bool policyVerify = false;
    long long policyCompared = 0, policyMismatches = 0;
};
double nowMs() { return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now().time_since_epoch()).count(); }
// CPU time actually spent by this thread: tells real work from blocking on the GPU.
double cpuMs() { timespec ts; clock_gettime(CLOCK_THREAD_CPUTIME_ID, &ts); return ts.tv_sec * 1e3 + ts.tv_nsec / 1e6; }
}

extern "C" JNIEXPORT jlong JNICALL
Java_ai_flow_modeld_MnnModel_nativeCreate(JNIEnv* env, jclass, jstring path, jboolean gpu) {
    const char* p = env->GetStringUTFChars(path, nullptr);
    auto* net = new Net();
    const bool singlePolicy = !gpu && std::strcmp(p, "/sdcard/flowpilot/selfdrive/assets/models/v0111/policy.mnn") == 0
            && access("/sdcard/flowpilot/policy-un-hilo-prueba", F_OK) == 0;
    net->policyVerify = singlePolicy && access("/sdcard/flowpilot/policy-hilos-verifica", F_OK) == 0;
    net->interp.reset(MNN::Interpreter::createFromFile(p));
    env->ReleaseStringUTFChars(path, p);
    if (!net->interp) { delete net; return 0; }
    MNN::ScheduleConfig cfg;
    cfg.type = gpu ? MNN_FORWARD_OPENCL : MNN_FORWARD_CPU;
    net->gpu = gpu;
    cfg.backupType = MNN_FORWARD_CPU;
    cfg.numThread = gpu ? 4 : 2;   // GPU: 4 = MNN_GPU_TUNING_WIDE (CPU meaning would be threads)
    if (singlePolicy) cfg.numThread = 1;
    if (!gpu) __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "CPU threads=%d policy_verify=%s", cfg.numThread, net->policyVerify ? "true" : "false");
    // 0.74: /sdcard/flowpilot/mnn-gpu-modo holds another OpenCL mode to try (e.g. 68 = wide tuning + buffer,
    // 132 = wide tuning + image, 8 = normal tuning). /sdcard/flowpilot/mnn-equivalencia also runs every frame with the
    // default mode 4 and logs the largest output difference.
    if (gpu) {
        if (FILE* f = fopen("/sdcard/flowpilot/mnn-gpu-modo", "r")) { int m = 0; if (fscanf(f, "%d", &m) == 1 && m > 0) net->gpuMode = m; fclose(f); }
        cfg.numThread = net->gpuMode;
    }
    MNN::BackendConfig bc;
    // Full precision on the GPU too: inside the app, «Normal» (partly FP16 on the Mali) gave the
    // same saturated output for almost every frame; High matches the PC's ONNX FP32 exactly (checked with a
    // real frame dumped from the app). /sdcard/flowpilot/v11-normal brings Normal back, for experiments only.
    bool normal = access("/sdcard/flowpilot/v11-normal", F_OK) == 0;
    bc.precision = (gpu && normal) ? MNN::BackendConfig::Precision_Normal : MNN::BackendConfig::Precision_High;
    if (gpu) __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "GPU precision %s, modo %d", normal ? "Normal" : "High", net->gpuMode);
    cfg.backendConfig = &bc;
    net->session = net->interp->createSession(cfg);
    if (!net->session) { delete net; return 0; }
    if (gpu && net->gpuMode != 4 && access("/sdcard/flowpilot/mnn-equivalencia", F_OK) == 0) {
        MNN::ScheduleConfig refCfg = cfg; refCfg.numThread = 4;
        net->ref = net->interp->createSession(refCfg);
        __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "equivalencia: sesión de referencia modo 4 %s", net->ref ? "creada" : "NO creada");
    }
    if (net->policyVerify) {
        MNN::ScheduleConfig refCfg = cfg; refCfg.numThread = 2;
        net->ref = net->interp->createSession(refCfg);
        if (!net->ref) { net->interp->releaseSession(net->session); delete net; return 0; }
    }
    return reinterpret_cast<jlong>(net);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ai_flow_modeld_MnnModel_nativeRun(JNIEnv* env, jclass, jlong h, jobjectArray names, jobjectArray inputs,
                                       jstring outName, jfloatArray out) {
    auto* net = reinterpret_cast<Net*>(h);
    if (!net) return JNI_FALSE;
    double t0 = nowMs();
    jsize n = env->GetArrayLength(names);
    // OpenCL copies from the host tensor asynchronously: it must outlive runSession, or the GPU reads freed
    // memory (mostly zeros) and the output barely depends on the image (found: the vision output
    // stayed identical while the camera changed; on CPU it varied every frame).
    std::vector<std::unique_ptr<MNN::Tensor>> hosts;
    for (jsize i = 0; i < n; i++) {
        auto jname = (jstring) env->GetObjectArrayElement(names, i);
        auto data = (jfloatArray) env->GetObjectArrayElement(inputs, i);
        const char* name = env->GetStringUTFChars(jname, nullptr);
        MNN::Tensor* t = net->interp->getSessionInput(net->session, name);
        env->ReleaseStringUTFChars(jname, name);
        if (!t) return JNI_FALSE;
        jsize len = env->GetArrayLength(data);
        if (len != t->elementSize()) return JNI_FALSE;
        if (net->gpu) {
            // GPU: map the input and write into it (MNN's documented path for device tensors).
            void* p = t->map(MNN::Tensor::MAP_TENSOR_WRITE, MNN::Tensor::CAFFE);
            if (!p) return JNI_FALSE;
            env->GetFloatArrayRegion(data, 0, len, (jfloat*) p);
            t->unmap(MNN::Tensor::MAP_TENSOR_WRITE, MNN::Tensor::CAFFE, p);
        } else {
            hosts.emplace_back(new MNN::Tensor(t, MNN::Tensor::CAFFE));
            MNN::Tensor& host = *hosts.back();
            env->GetFloatArrayRegion(data, 0, len, host.host<float>());
            t->copyFromHostTensor(&host);
            if (net->policyVerify && net->ref) {
                const char* refName = env->GetStringUTFChars(jname, nullptr);
                MNN::Tensor* refInput = net->interp->getSessionInput(net->ref, refName);
                env->ReleaseStringUTFChars(jname, refName);
                if (!refInput || refInput->elementSize() != len) return JNI_FALSE;
                refInput->copyFromHostTensor(&host);
            }
        }
        env->DeleteLocalRef(jname); env->DeleteLocalRef(data);
    }
    double t1 = nowMs();
    if (net->interp->runSession(net->session) != MNN::NO_ERROR) return JNI_FALSE;
    const char* on = env->GetStringUTFChars(outName, nullptr);
    MNN::Tensor* o = net->interp->getSessionOutput(net->session, on);
    env->ReleaseStringUTFChars(outName, on);
    if (!o) return JNI_FALSE;
    MNN::Tensor host(o, MNN::Tensor::CAFFE);
    if (!o->copyToHostTensor(&host)) return JNI_FALSE;   // waits for the GPU: compute time ends here
    double t2 = nowMs();
    jsize len = env->GetArrayLength(out);
    if (len != host.elementSize()) return JNI_FALSE;
    if (net->policyVerify && net->ref) {
        if (net->interp->runSession(net->ref) != MNN::NO_ERROR) return JNI_FALSE;
        const char* refName = env->GetStringUTFChars(outName, nullptr);
        MNN::Tensor* refOutput = net->interp->getSessionOutput(net->ref, refName);
        env->ReleaseStringUTFChars(outName, refName);
        if (!refOutput) return JNI_FALSE;
        MNN::Tensor refHost(refOutput, MNN::Tensor::CAFFE);
        if (!refOutput->copyToHostTensor(&refHost) || refHost.elementSize() != len) return JNI_FALSE;
        long long differences = 0;
        for (jsize i=0; i<len; ++i) {
            if (!std::isfinite(host.host<float>()[i]) || !std::isfinite(refHost.host<float>()[i])
                    || std::memcmp(host.host<float>()+i, refHost.host<float>()+i, sizeof(float)) != 0) ++differences;
        }
        net->policyCompared += len; net->policyMismatches += differences;
        __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "POLICY_THREADS_EQ values=%lld mismatches=%lld", net->policyCompared, net->policyMismatches);
        if (differences) {
            env->SetFloatArrayRegion(out, 0, len, refHost.host<float>());
            auto* rejected=net->session; net->session=net->ref; net->ref=nullptr; net->policyVerify=false;
            net->interp->releaseSession(rejected);
            __android_log_print(ANDROID_LOG_ERROR, "PrexMNN", "POLICY_THREADS_FALLBACK two threads");
            return JNI_TRUE;
        }
    }
    env->SetFloatArrayRegion(out, 0, len, host.host<float>());
    net->tIn += t1 - t0; net->tRun += t2 - t1; net->tOut += nowMs() - t2;
    if (++net->n == 50) {
        __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "subir %.1f ms, calcular+bajar %.1f ms, copiar salida %.1f ms",
                            net->tIn / 50, net->tRun / 50, net->tOut / 50);
        net->tIn = net->tRun = net->tOut = 0; net->n = 0;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_ai_flow_modeld_MnnModel_nativeRelease(JNIEnv*, jclass, jlong h) {
    auto* net = reinterpret_cast<Net*>(h);
    if (!net) return;
    if (net->ref) net->interp->releaseSession(net->ref);
    if (net->session) net->interp->releaseSession(net->session);
    delete net;
}

// Vision fast path: inputs already laid out as MNN's GPU format NC4HW4 (channels grouped by
// 4, interleaved per pixel) in direct buffers shared with Java, so the upload is a plain copy instead of
// a CPU reorder (measured 8-9 ms of the ~47 ms per frame).
static bool copyInC4(JNIEnv* env, Net* net, const char* name, jobject buf, std::shared_ptr<MNN::Tensor>& keep, MNN::Session* session = nullptr) {
    MNN::Tensor* t = net->interp->getSessionInput(session ? session : net->session, name);
    if (!t) return false;
    void* data = env->GetDirectBufferAddress(buf);
    jlong cap = env->GetDirectBufferCapacity(buf);
    std::shared_ptr<MNN::Tensor> host(MNN::Tensor::create(t->shape(), halide_type_of<float>(), data, MNN::Tensor::CAFFE_C4));
    if (!data || cap < (jlong) host->elementSize()) return false;   // capacity of a FloatBuffer is in elements
    t->copyFromHostTensor(host.get());
    keep = host;   // must outlive runSession (asynchronous OpenCL copy)
    return true;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ai_flow_modeld_MnnModel_nativeRunVisionC4(JNIEnv* env, jclass, jlong h, jobject img, jobject big, jfloatArray out) {
    auto* net = reinterpret_cast<Net*>(h);
    if (!net) return JNI_FALSE;
    double t0 = nowMs();
    std::shared_ptr<MNN::Tensor> keepImg, keepBig;
    if (!copyInC4(env, net, "img", img, keepImg) || !copyInC4(env, net, "big_img", big, keepBig)) return JNI_FALSE;
    double t1 = nowMs(), c1 = cpuMs();
    if (net->interp->runSession(net->session) != MNN::NO_ERROR) return JNI_FALSE;
    double tLaunched = nowMs(), cLaunched = cpuMs();
    MNN::Tensor* o = net->interp->getSessionOutput(net->session, "outputs");
    // Profile (0.72): /sdcard/flowpilot/perfil-espera-gpu waits for the GPU to finish before the read, so
    // the read time is the copy alone. Same outputs; it only moves the wait that copyToHostTensor does anyway.
    static const bool waitFirst = access("/sdcard/flowpilot/perfil-espera-gpu", F_OK) == 0;
    if (waitFirst) o->wait(MNN::Tensor::MAP_TENSOR_READ, true);
    double tReady = nowMs();
    MNN::Tensor host(o, MNN::Tensor::CAFFE);
    if (!o->copyToHostTensor(&host)) return JNI_FALSE;   // a failed GPU read left the previous output: report it
    double t2 = nowMs(), c2 = cpuMs();
    jsize len = env->GetArrayLength(out);
    if (len != host.elementSize()) return JNI_FALSE;
    env->SetFloatArrayRegion(out, 0, len, host.host<float>());
    if (net->ref) {   // equivalence check against the default mode, same inputs
        std::shared_ptr<MNN::Tensor> rImg, rBig;
        if (copyInC4(env, net, "img", img, rImg, net->ref) && copyInC4(env, net, "big_img", big, rBig, net->ref)
                && net->interp->runSession(net->ref) == MNN::NO_ERROR) {
            MNN::Tensor* ro = net->interp->getSessionOutput(net->ref, "outputs");
            MNN::Tensor rhost(ro, MNN::Tensor::CAFFE);
            if (ro->copyToHostTensor(&rhost) && rhost.elementSize() == host.elementSize()) {
                const float* a = host.host<float>(); const float* b = rhost.host<float>();
                for (int i = 0; i < host.elementSize(); i++) {
                    double d = std::fabs((double) a[i] - b[i]); if (d > net->maxDiff) net->maxDiff = d;
                    if (a[i] != b[i]) net->diffCount++;
                }
                net->compared += host.elementSize(); net->eqN++;
            }
        }
    }
    net->cLaunch += cLaunched - c1; net->cRead += c2 - cLaunched;
    net->tIn += t1 - t0; net->tRun += t2 - t1; net->tOut += nowMs() - t2;
    net->tLaunch += tLaunched - t1; net->tWait += tReady - tLaunched; net->tRead += t2 - tReady;
    if (++net->n == 50) {
        __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "C4: subir %.1f ms, calcular+bajar %.1f ms", net->tIn / 50, net->tRun / 50);
        __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "C4 desglose: lanzar %.1f ms, esperar GPU %.1f ms, bajar %.1f ms, salida %.1f ms%s; CPU del hilo: lanzar %.1f ms, esperar+bajar %.1f ms",
                            net->tLaunch / 50, net->tWait / 50, net->tRead / 50, net->tOut / 50, waitFirst ? " (espera explícita)" : "",
                            net->cLaunch / 50, net->cRead / 50);
        if (net->ref) __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "C4 equivalencia modo %d vs 4: %d fotogramas, máx dif %.3g, valores distintos %lld de %lld",
                                          net->gpuMode, net->eqN, net->maxDiff, net->diffCount, net->compared);
        net->tIn = net->tRun = net->tOut = net->tLaunch = net->tWait = net->tRead = net->cLaunch = net->cRead = 0; net->n = 0;
    }
    return JNI_TRUE;
}

// ---- Module (Express) path, as MNN's ModuleBasic ----
// The Interpreter/Session path on OpenCL ran the vision on a stale input most of the time (the output
// stayed identical while the image changed); ModuleBasic, with the same .mnn on the same GPU, was correct.
#include <MNN/expr/Module.hpp>
#include <MNN/expr/Executor.hpp>
#include <MNN/expr/ExprCreator.hpp>
namespace {
struct Mod {
    std::shared_ptr<MNN::Express::Executor::RuntimeManager> rt;
    std::shared_ptr<MNN::Express::Module> m;
    std::vector<std::vector<int>> dims;
    double tIn = 0, tRun = 0; int n = 0;
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_ai_flow_modeld_MnnModel_nativeCreateModule(JNIEnv* env, jclass, jstring path, jboolean gpu,
                                                jobjectArray inNames, jstring outName) {
    using namespace MNN::Express;
    MNN::ScheduleConfig cfg;
    cfg.type = gpu ? MNN_FORWARD_OPENCL : MNN_FORWARD_CPU;
    cfg.backupType = MNN_FORWARD_CPU;
    cfg.numThread = gpu ? 4 : 2;
    MNN::BackendConfig bc;
    bc.precision = gpu ? MNN::BackendConfig::Precision_Normal : MNN::BackendConfig::Precision_High;
    cfg.backendConfig = &bc;
    auto* mod = new Mod();
    mod->rt.reset(Executor::RuntimeManager::createRuntimeManager(cfg));
    std::vector<std::string> ins;
    for (jsize i = 0; i < env->GetArrayLength(inNames); i++) {
        auto s = (jstring) env->GetObjectArrayElement(inNames, i);
        const char* c = env->GetStringUTFChars(s, nullptr); ins.emplace_back(c); env->ReleaseStringUTFChars(s, c);
    }
    const char* on = env->GetStringUTFChars(outName, nullptr); std::string out(on); env->ReleaseStringUTFChars(outName, on);
    const char* p = env->GetStringUTFChars(path, nullptr);
    Module::Config mc;
    mod->m.reset(Module::load(ins, {out}, p, mod->rt, &mc));
    env->ReleaseStringUTFChars(path, p);
    if (!mod->m) { delete mod; return 0; }
    for (auto& i : mod->m->getInfo()->inputs) mod->dims.push_back(i.dim);
    __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "Module cargado (%s), %zu entradas", gpu ? "GPU" : "CPU", mod->dims.size());
    return reinterpret_cast<jlong>(mod);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ai_flow_modeld_MnnModel_nativeRunModule(JNIEnv* env, jclass, jlong h, jobjectArray inputs, jfloatArray out) {
    using namespace MNN::Express;
    auto* mod = reinterpret_cast<Mod*>(h);
    if (!mod) return JNI_FALSE;
    double t0 = nowMs();
    std::vector<VARP> vars;
    for (size_t i = 0; i < mod->dims.size(); i++) {
        auto data = (jfloatArray) env->GetObjectArrayElement(inputs, (jsize) i);
        VARP v = _Input(mod->dims[i], NCHW, halide_type_of<float>());
        jsize len = env->GetArrayLength(data);
        if (len != v->getInfo()->size) return JNI_FALSE;
        env->GetFloatArrayRegion(data, 0, len, v->writeMap<float>());
        v->unMap();
        vars.push_back(v);
        env->DeleteLocalRef(data);
    }
    double t1 = nowMs();
    auto outs = mod->m->onForward(vars);
    if (outs.empty()) return JNI_FALSE;
    const float* r = outs[0]->readMap<float>();
    if (!r) return JNI_FALSE;
    jsize len = env->GetArrayLength(out);
    if (len != outs[0]->getInfo()->size) return JNI_FALSE;
    env->SetFloatArrayRegion(out, 0, len, r);
    mod->tIn += t1 - t0; mod->tRun += nowMs() - t1;
    if (++mod->n == 50) {
        __android_log_print(ANDROID_LOG_INFO, "PrexMNN", "Module: subir %.1f ms, calcular+bajar %.1f ms", mod->tIn / 50, mod->tRun / 50);
        mod->tIn = mod->tRun = 0; mod->n = 0;
    }
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_ai_flow_modeld_MnnModel_nativeReleaseModule(JNIEnv*, jclass, jlong h) {
    delete reinterpret_cast<Mod*>(h);
}
