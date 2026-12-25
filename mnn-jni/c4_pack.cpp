#include <jni.h>
#include <cstddef>
#include <climits>
namespace {
void pack(const float* old,const float* cur,float* out,std::size_t hw){
 for(std::size_t g=0;g<3;g++){
  const float* a=g==0?old:g==1?old+4*hw:cur+2*hw;
  const float* b=g==1?cur:a+2*hw;float* dst=out+g*hw*4;
  for(std::size_t p=0;p<hw;p++){dst[4*p]=a[p];dst[4*p+1]=a[hw+p];dst[4*p+2]=b[p];dst[4*p+3]=b[hw+p];}
 }
}
}
extern "C" JNIEXPORT jboolean JNICALL Java_ai_flow_modeld_MnnModel_nativePackC4(JNIEnv* env,jclass,jfloatArray old,jfloatArray current,jobject output,jint hw){
 if(!old||!current||!output||hw<=0||hw>INT_MAX/12)return JNI_FALSE;
 const jlong n=hw;if(env->GetArrayLength(old)!=6*n||env->GetArrayLength(current)!=6*n)return JNI_FALSE;
 jclass cls=env->GetObjectClass(output);jmethodID ro=env->GetMethodID(cls,"isReadOnly","()Z");
 if(!ro||env->ExceptionCheck()||env->CallBooleanMethod(output,ro))return JNI_FALSE;
 auto* dst=static_cast<float*>(env->GetDirectBufferAddress(output));
 if(!dst||env->GetDirectBufferCapacity(output)<12*n)return JNI_FALSE;
 jfloat* a=env->GetFloatArrayElements(old,nullptr);if(!a)return JNI_FALSE;
 jfloat* b=env->GetFloatArrayElements(current,nullptr);if(!b){env->ReleaseFloatArrayElements(old,a,JNI_ABORT);return JNI_FALSE;}
 pack(a,b,dst,hw);
 env->ReleaseFloatArrayElements(current,b,JNI_ABORT);env->ReleaseFloatArrayElements(old,a,JNI_ABORT);return JNI_TRUE;
}
