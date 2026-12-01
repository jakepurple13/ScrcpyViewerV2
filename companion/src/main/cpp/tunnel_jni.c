/*
 * JNI glue between HevTunnel (capture/tunnel/HevTunnel.kt) and the vendored
 * hev-socks5-tunnel. It replaces hev's own src/hev-jni.c (left out of the
 * build, see Android.mk) so the natives bind to our class by their JNI names
 * and the config is passed as a string instead of a file.
 *
 * hev runs on one worker thread: start hands it the config and the tun fd,
 * stop asks it to quit and joins it. The tun fd stays the caller's: hev never
 * closes an fd it was given, so the caller closes it after stop returns.
 */

#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

#include <android/log.h>

#include "hev-main.h"

#define TAG "HevTunnel"

typedef struct
{
    unsigned char *config;
    unsigned int config_len;
    int fd;
} WorkerArgs;

static atomic_int is_running;
static int thread_joinable;
static pthread_t worker;
static pthread_mutex_t mutex = PTHREAD_MUTEX_INITIALIZER;

static void *
worker_main (void *data)
{
    WorkerArgs *args = data;
    int res;

    __android_log_print (ANDROID_LOG_INFO, TAG, "hev start fd=%d", args->fd);
    res = hev_socks5_tunnel_main_from_str (args->config, args->config_len,
                                           args->fd);
    __android_log_print (res < 0 ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, TAG,
                         "hev exit res=%d", res);

    atomic_store_explicit (&is_running, 0, memory_order_release);
    free (args->config);
    free (args);
    return NULL;
}

JNIEXPORT jboolean JNICALL
Java_com_programmersbox_scrcpyviewer_capture_tunnel_HevTunnel_nativeStart (
    JNIEnv *env, jclass klass, jstring config, jint fd)
{
    jboolean result = JNI_FALSE;
    const char *chars;
    WorkerArgs *args;
    size_t len;

    pthread_mutex_lock (&mutex);

    if (atomic_load_explicit (&is_running, memory_order_acquire))
        goto exit;

    /* A worker that ended on its own (bad config, tun error) is reaped here. */
    if (thread_joinable) {
        pthread_join (worker, NULL);
        thread_joinable = 0;
    }

    args = calloc (1, sizeof (WorkerArgs));
    if (!args)
        goto exit;
    args->fd = fd;

    chars = (*env)->GetStringUTFChars (env, config, NULL);
    if (!chars) {
        free (args);
        goto exit;
    }
    len = strlen (chars);
    args->config = malloc (len + 1);
    if (args->config)
        memcpy (args->config, chars, len + 1);
    (*env)->ReleaseStringUTFChars (env, config, chars);
    if (!args->config) {
        free (args);
        goto exit;
    }
    args->config_len = (unsigned int)len;

    atomic_store_explicit (&is_running, 1, memory_order_release);
    if (pthread_create (&worker, NULL, worker_main, args) != 0) {
        atomic_store_explicit (&is_running, 0, memory_order_release);
        free (args->config);
        free (args);
        goto exit;
    }

    thread_joinable = 1;
    result = JNI_TRUE;
exit:
    pthread_mutex_unlock (&mutex);
    return result;
}

JNIEXPORT void JNICALL
Java_com_programmersbox_scrcpyviewer_capture_tunnel_HevTunnel_nativeStop (
    JNIEnv *env, jclass klass)
{
    pthread_mutex_lock (&mutex);

    if (thread_joinable) {
        /* hev keeps a stop that comes before its loop starts, so this cannot
         * be lost to a worker that is still initialising. */
        if (atomic_load_explicit (&is_running, memory_order_acquire))
            hev_socks5_tunnel_quit ();
        pthread_join (worker, NULL);
        thread_joinable = 0;
        atomic_store_explicit (&is_running, 0, memory_order_release);
    }

    pthread_mutex_unlock (&mutex);
}

JNIEXPORT jboolean JNICALL
Java_com_programmersbox_scrcpyviewer_capture_tunnel_HevTunnel_nativeIsRunning (
    JNIEnv *env, jclass klass)
{
    return atomic_load_explicit (&is_running, memory_order_acquire) ? JNI_TRUE
                                                                    : JNI_FALSE;
}

JNIEXPORT jlongArray JNICALL
Java_com_programmersbox_scrcpyviewer_capture_tunnel_HevTunnel_nativeStats (
    JNIEnv *env, jclass klass)
{
    size_t tx_packets, tx_bytes, rx_packets, rx_bytes;
    jlong values[4];
    jlongArray res;

    hev_socks5_tunnel_stats (&tx_packets, &tx_bytes, &rx_packets, &rx_bytes);
    values[0] = (jlong)tx_packets;
    values[1] = (jlong)tx_bytes;
    values[2] = (jlong)rx_packets;
    values[3] = (jlong)rx_bytes;

    res = (*env)->NewLongArray (env, 4);
    if (res)
        (*env)->SetLongArrayRegion (env, res, 0, 4, values);
    return res;
}
