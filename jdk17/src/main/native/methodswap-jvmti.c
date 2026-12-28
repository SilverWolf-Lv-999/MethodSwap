#include <jni.h>
#include <jvmti.h>
#include <stdio.h>
#include <string.h>
#include <windows.h>

static jvmtiEnv *methodswap_jvmti = NULL;
static jboolean methodswap_can_pop_frame = JNI_FALSE;
static jint methodswap_initialization_error = -2000;
static char methodswap_last_frame[512];

__declspec(dllexport) const char * __cdecl getLastFrameName(void) {
    return methodswap_last_frame;
}

static jint initializeJvmti(JavaVM *virtual_machine) {
    if (methodswap_can_pop_frame) {
        return JNI_OK;
    }
    if ((*virtual_machine)->GetEnv(virtual_machine, (void **) &methodswap_jvmti, JVMTI_VERSION_1_2) != JNI_OK || methodswap_jvmti == NULL) {
        return JNI_ERR;
    }
    jvmtiCapabilities potential_capabilities;
    jvmtiCapabilities capabilities;
    memset(&potential_capabilities, 0, sizeof(potential_capabilities));
    memset(&capabilities, 0, sizeof(capabilities));
    jvmtiError potential_error = (*methodswap_jvmti)->GetPotentialCapabilities(methodswap_jvmti, &potential_capabilities);
    if (potential_error != JVMTI_ERROR_NONE) {
        methodswap_initialization_error = -2000 - potential_error;
        return JNI_OK;
    }
    if (!potential_capabilities.can_pop_frame || !potential_capabilities.can_suspend) {
        methodswap_initialization_error = -2000;
        return JNI_OK;
    }
    capabilities.can_pop_frame = 1;
    capabilities.can_suspend = 1;
    jvmtiError add_error = (*methodswap_jvmti)->AddCapabilities(methodswap_jvmti, &capabilities);
    methodswap_can_pop_frame = add_error == JVMTI_ERROR_NONE;
    methodswap_initialization_error = add_error == JVMTI_ERROR_NONE ? 0 : -1000 - add_error;
    return JNI_OK;
}

JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM *virtual_machine, char *options, void *reserved) {
    return initializeJvmti(virtual_machine);
}

JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM *virtual_machine, char *options, void *reserved) {
    return initializeJvmti(virtual_machine);
}

__declspec(dllexport) jint __cdecl popTopLambdaFrames(const char *class_signature, jint before_deletion) {
    JavaVM *virtual_machines[1];
    jsize virtual_machine_count = 0;
    if (JNI_GetCreatedJavaVMs(virtual_machines, 1, &virtual_machine_count) != JNI_OK || virtual_machine_count == 0) {
        return -1;
    }
    JNIEnv *jni = NULL;
    if ((*virtual_machines[0])->GetEnv(virtual_machines[0], (void **) &jni, JNI_VERSION_1_8) != JNI_OK) return -3;
    jvmtiEnv *jvmti = methodswap_jvmti;
    if (jvmti == NULL) {
        initializeJvmti(virtual_machines[0]);
        jvmti = methodswap_jvmti;
    }
    if (jvmti == NULL) {
        return -2;
    }
    if (!methodswap_can_pop_frame) {
        return methodswap_initialization_error;
    }
    jvmtiStackInfo *stack_infos = NULL;
    jint thread_count = 0;
    jvmtiError stack_error = (*jvmti)->GetAllStackTraces(jvmti, 256, &stack_infos, &thread_count);
    if (stack_error != JVMTI_ERROR_NONE) {
        return -4;
    }
    jint popped_count = 0;
    jint matching_lambda_frames = 0;
    for (jint index = 0; index < thread_count; index++) {
        jvmtiStackInfo *stack_info = &stack_infos[index];
        if (stack_info->frame_count < 1) {
            continue;
        }
        jboolean has_lambda_frame = JNI_FALSE;
        for (jint depth = 0; depth < stack_info->frame_count; depth++) {
            jclass declaring_class = NULL;
            char *signature = NULL;
            char *method_name = NULL;
            if ((*jvmti)->GetMethodDeclaringClass(jvmti, stack_info->frame_buffer[depth].method, &declaring_class) == JVMTI_ERROR_NONE
                    && (*jvmti)->GetClassSignature(jvmti, declaring_class, &signature, NULL) == JVMTI_ERROR_NONE
                    && signature != NULL && strcmp(signature, class_signature) == 0
                    && (*jvmti)->GetMethodName(jvmti, stack_info->frame_buffer[depth].method, &method_name, NULL, NULL) == JVMTI_ERROR_NONE
                    && method_name != NULL && strncmp(method_name, "lambda$", 7) == 0) {
                has_lambda_frame = JNI_TRUE;
                matching_lambda_frames++;
            }
            if (declaring_class != NULL) (*jni)->DeleteLocalRef(jni, declaring_class);
            if (signature != NULL) {
                (*jvmti)->Deallocate(jvmti, (unsigned char *) signature);
            }
            if (method_name != NULL) {
                (*jvmti)->Deallocate(jvmti, (unsigned char *) method_name);
            }
        }
        if (!has_lambda_frame) {
            continue;
        }
        ULONGLONG deadline = GetTickCount64() + 1500;
        while (GetTickCount64() < deadline) {
            jvmtiError suspend_error = (*jvmti)->SuspendThread(jvmti, stack_info->thread);
            if (suspend_error != JVMTI_ERROR_NONE) {
                snprintf(methodswap_last_frame, sizeof(methodswap_last_frame), "suspend=%d", suspend_error);
                break;
            }
            jvmtiFrameInfo current_frame;
            jint frame_count = 0;
            jboolean current_matches = JNI_FALSE;
            jvmtiError current_error = (*jvmti)->GetStackTrace(jvmti, stack_info->thread, 0, 1, &current_frame, &frame_count);
            if (current_error == JVMTI_ERROR_NONE && frame_count == 1) {
                jclass current_class = NULL;
                char *current_signature = NULL;
                char *method_name = NULL;
                if ((*jvmti)->GetMethodDeclaringClass(jvmti, current_frame.method, &current_class) == JVMTI_ERROR_NONE
                        && (*jvmti)->GetClassSignature(jvmti, current_class, &current_signature, NULL) == JVMTI_ERROR_NONE
                        && current_signature != NULL
                        && (*jvmti)->GetMethodName(jvmti, current_frame.method, &method_name, NULL, NULL) == JVMTI_ERROR_NONE
                        && method_name != NULL) {
                    snprintf(methodswap_last_frame, sizeof(methodswap_last_frame), "%s.%s", current_signature, method_name);
                    current_matches = strcmp(current_signature, class_signature) == 0 && strncmp(method_name, "lambda$", 7) == 0;
                }
                if (current_class != NULL) (*jni)->DeleteLocalRef(jni, current_class);
                if (current_signature != NULL) {
                    (*jvmti)->Deallocate(jvmti, (unsigned char *) current_signature);
                }
                if (method_name != NULL) {
                    (*jvmti)->Deallocate(jvmti, (unsigned char *) method_name);
                }
            }
            jvmtiError pop_error = current_matches ? (*jvmti)->PopFrame(jvmti, stack_info->thread) : JVMTI_ERROR_OPAQUE_FRAME;
            if ((*jvmti)->ResumeThread(jvmti, stack_info->thread) != JVMTI_ERROR_NONE) break;
            if (current_matches && pop_error == JVMTI_ERROR_NONE) {
                popped_count++;
                break;
            }
            Sleep(0);
        }
    }
    (*jvmti)->Deallocate(jvmti, (unsigned char *) stack_infos);
    if (before_deletion && popped_count != matching_lambda_frames) return -3000 - (matching_lambda_frames - popped_count);
    return popped_count > 0 ? popped_count : matching_lambda_frames == 0 ? 0 : -3000 - matching_lambda_frames;
}
