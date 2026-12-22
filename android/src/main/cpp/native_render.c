/* SPDX-License-Identifier: GPL-3.0-only
 * One synchronous renderer on a background Java thread. No borrowed Java
 * pointers survive a call into Java. Exceptions raised by the sink propagate
 * to the caller unchanged, including cancellation and filesystem errors. */
#include <jni.h>
#include <stdlib.h>
#include <stdint.h>
#include "host/studio_render.h"
#include "app/store.h"

enum { CHUNK=1024, FACTORY_BYTES=191190 };
_Static_assert(sizeof(jshort)==sizeof(int16_t) && STUDIO_CHANNELS==16 && STUDIO_BLOCK==64,
               "NativeRender audio contract");
_Static_assert(STUDIO_MAX_BARS==1024 && STUDIO_MAX_TAIL==1323529 && STUDIO_RATE==44118 &&
               STORE_PMAX==52992u, "NativeRender limits");

typedef struct {
    JNIEnv *env;
    jobject bridge;
    jmethodID begin, write;
    jshortArray block;
    studio_info info;
    unsigned begun, pending;
} stream;

static int flush_audio(stream *s)
{
    if (!s->pending) return 0;
    JNIEnv *env=s->env;
    (*env)->CallVoidMethod(env,s->bridge,s->write,(jint)s->pending);
    s->pending=0;
    return (*env)->ExceptionCheck(env);
}

static int emit(void *context,const int16_t *pcm,unsigned frames)
{
    stream *s=context;
    JNIEnv *env=s->env;
    if (!s->begun) {
        if (pcm || frames) return 1;
        const studio_info *m=&s->info;
        jint fields[10]={(jint)m->bpm10,(jint)m->bars,(jint)m->song,
                         (jint)m->music_frames,(jint)m->total_frames};
        for (int i=0;i<5;i++) fields[5+i]=(jint)m->engine[i];
        jintArray meta=(*env)->NewIntArray(env,10);
        if (!meta) return 1;
        (*env)->SetIntArrayRegion(env,meta,0,10,fields);
        if ((*env)->ExceptionCheck(env)) return 1;
        (*env)->CallVoidMethod(env,s->bridge,s->begin,meta);
        s->begun=1;
        return (*env)->ExceptionCheck(env);
    }
    if (!pcm || !frames || frames>CHUNK-s->pending) return 1;
    (*env)->SetShortArrayRegion(env,s->block,(jsize)(s->pending*STUDIO_CHANNELS),
                                (jsize)(frames*STUDIO_CHANNELS),(const jshort *)pcm);
    if ((*env)->ExceptionCheck(env)) return 1;
    s->pending+=frames;
    return s->pending==CHUNK && flush_audio(s);
}

JNIEXPORT jint JNICALL
Java_io_github_yukurguz_sloopprojects_NativeRender_version(JNIEnv *env,jclass type)
{
    (void)env; (void)type;
    return 2;
}

JNIEXPORT jint JNICALL
Java_io_github_yukurguz_sloopprojects_NativeRender_samples0(JNIEnv *env,jclass type,jbyteArray input)
{
    (void)type;
    if (!input || (*env)->GetArrayLength(env,input)!=FACTORY_BYTES) return STUDIO_EXTERNAL_BANK;
    uint8_t *bytes=malloc(FACTORY_BYTES);
    if (!bytes) return -1;
    (*env)->GetByteArrayRegion(env,input,0,FACTORY_BYTES,(jbyte *)bytes);
    int rc=(*env)->ExceptionCheck(env) ? STUDIO_INVALID : studio_samples(bytes,FACTORY_BYTES);
    free(bytes);
    return rc;
}

JNIEXPORT jint JNICALL
Java_io_github_yukurguz_sloopprojects_NativeRender_render0(JNIEnv *env,jclass type,
        jbyteArray project,jint bars,jint tail,jobject bridge,jshortArray pcm)
{
    (void)type;
    if (!project || !bridge || !pcm) return STUDIO_INVALID;
    jsize len=(*env)->GetArrayLength(env,project);
    if (len<16 || (unsigned)len>STORE_PMAX) return STUDIO_INVALID;
    if (((unsigned)bars & ~STUDIO_SONG)>STUDIO_MAX_BARS || (unsigned)bars==STUDIO_SONG ||
            (unsigned)tail>STUDIO_MAX_TAIL ||
            (*env)->GetArrayLength(env,pcm)!=CHUNK*STUDIO_CHANNELS) return STUDIO_RANGE;
    stream s={.env=env,.bridge=bridge,.block=pcm};
    jclass cls=(*env)->GetObjectClass(env,bridge);
    if (!cls) return -1;
    s.begin=(*env)->GetMethodID(env,cls,"begin","([I)V");
    if (!s.begin) return -1;
    s.write=(*env)->GetMethodID(env,cls,"write","(I)V");
    if (!s.write) return -1;
    uint8_t *bytes=malloc((size_t)len);
    if (!bytes) return -1;
    (*env)->GetByteArrayRegion(env,project,0,len,(jbyte *)bytes);
    int rc=(*env)->ExceptionCheck(env) ? STUDIO_INVALID :
        studio_render(bytes,(unsigned)len,(unsigned)bars,(unsigned)tail,emit,&s,&s.info);
    free(bytes);
    if (rc==STUDIO_OK && flush_audio(&s)) rc=STUDIO_CANCELLED;
    return rc;
}

/* Positive byte count, or the negative of a studio error. A Java array is
 * updated only after the complete clip has been produced successfully. */
JNIEXPORT jint JNICALL
Java_io_github_yukurguz_sloopprojects_NativeRender_melody0(JNIEnv *env,jclass type,
        jbyteArray project,jint track,jbyteArray midi)
{
    (void)type;
    _Static_assert(STUDIO_CLIP_MAX==4096 && STUDIO_EMPTY==6,"NativeRender clip contract");
    if (!project || !midi) return -STUDIO_INVALID;
    jsize len=(*env)->GetArrayLength(env,project);
    if (len<16 || (unsigned)len>STORE_PMAX) return -STUDIO_INVALID;
    if (track<1 || track>4 || (*env)->GetArrayLength(env,midi)!=STUDIO_CLIP_MAX)
        return -STUDIO_RANGE;
    uint8_t *bytes=malloc((size_t)len+STUDIO_CLIP_MAX);
    if (!bytes) return -7;
    unsigned written=0;
    (*env)->GetByteArrayRegion(env,project,0,len,(jbyte *)bytes);
    int rc=(*env)->ExceptionCheck(env) ? STUDIO_INVALID :
        studio_clip(bytes,(unsigned)len,(unsigned)track,bytes+len,STUDIO_CLIP_MAX,&written);
    if (rc==STUDIO_OK) {
        if (!written || written>STUDIO_CLIP_MAX) rc=STUDIO_INVALID;
        else (*env)->SetByteArrayRegion(env,midi,0,(jsize)written,(const jbyte *)(bytes+len));
    }
    free(bytes);
    return rc==STUDIO_OK ? (jint)written : -rc;
}

