/* Sony IPC shell bridge, adapted from OpenMemories-Platform api/shell.c.
 * Copyright (c) 2017 ma1co. MIT; see LICENSE-OpenMemories-Platform.txt. */
#include <jni.h>
#include <dlfcn.h>
#include <string.h>
#include <stdint.h>

JNIEXPORT void JNICALL Java_com_a6kmods_ModsActivity_nativeExec(JNIEnv *env, jclass clazz, jstring command)
{
    (void)clazz;
    const char *cmd = (*env)->GetStringUTFChars(env, command, NULL);
    if (!cmd) return;
    const char *error = NULL;
    if (strlen(cmd) > 255) error = "Sony shell command exceeds 255 bytes";
    void *lib = error ? NULL : dlopen("libosal_uipc.so", RTLD_NOW);
    if (!error && !lib) error = "Cannot load Sony IPC library";
    int (*alloc_msg)(int, void **, int, int) = lib ? dlsym(lib, "osal_valloc_msg_wait") : NULL;
    int (*send_msg)(int, void *) = lib ? dlsym(lib, "osal_snd_msg") : NULL;
    if (!error && (!alloc_msg || !send_msg)) error = "Sony IPC shell API unavailable";
    if (!error) {
        char *msg = NULL;
        if (alloc_msg(0x94020a, (void **)&msg, 4 + strlen(cmd) + 1, 1))
            error = "Sony shell message allocation failed";
        else {
            *(uint32_t *)msg = 0x940005;
            strcpy(msg + 4, cmd);
            if (send_msg(0x94020a, msg)) error = "Sony shell request failed";
            /* Async message ownership passes to Sony, as in the upstream API. */
        }
    }
    /* Keep the IPC library loaded: async message delivery can outlive this call. */
    (*env)->ReleaseStringUTFChars(env, command, cmd);
    if (error) (*env)->ThrowNew(env, (*env)->FindClass(env, "java/io/IOException"), error);
}
