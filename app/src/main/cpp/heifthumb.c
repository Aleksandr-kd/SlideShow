// Извлечение ВСТРОЕННОЙ миниатюры (item 'thmb') из HEIC/HEIF через C API libheif.
//
// Зачем: у iPhone/Android HEIC основной кадр часто закодирован как grid из
// десятков HEVC-плиток (например, 48 плиток 512x512 для 4032x3024). libheif
// декодирует их ВСЕ, поэтому полный декод для плитки сетки крайне дорог.
// В файле же лежит готовая миниатюра ~320x240 (item типа 'thmb'): её декод в
// ~130 раз дешевле (замер на эмуляторе: 275 мс против 2 мс) и даёт корректные
// цвета — декодирует тот же libheif, а не системный HEVC-кодек (поэтому нет
// зелёных/фиолетовых помех).
//
// В обёртке com.aliyun:libheif этого API нет — только toRgba/imagesToRgba по
// top-level кадрам. Поэтому здесь мы подгружаем уже установленный libheif_jni.so
// через dlopen/dlsym и вызываем C-функции напрямую. Линковка на этапе сборки не
// нужна (и не размножает .so): libheif уже в APK как зависимость AAR.

#include <jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

#define LOG_TAG "HeifThumbNative"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

// --- Непрозрачные типы и ABI-совместимые объявления C API libheif ---
typedef struct heif_context heif_context;
typedef struct heif_image_handle heif_image_handle;
typedef struct heif_image heif_image;
typedef uint32_t heif_item_id;

// heif_error возвращается по значению. Поля совпадают с heif.h.
typedef struct {
    int code;
    int subcode;
    const char *message;
} heif_error_t;

enum { HEIF_COLORSPACE_RGB = 1 };
enum { HEIF_CHROMA_INTERLEAVED_RGBA = 11 };
enum { HEIF_CHANNEL_INTERLEAVED = 10 };

typedef heif_context *(*fn_context_alloc)(void);
typedef heif_error_t (*fn_read_from_memory)(heif_context *, const void *, size_t, const void *);
typedef heif_error_t (*fn_get_primary)(const heif_context *, heif_image_handle **);
typedef int (*fn_num_thumbnails)(const heif_image_handle *);
typedef int (*fn_list_thumbnails)(const heif_image_handle *, heif_item_id *, int);
typedef heif_error_t (*fn_get_image_handle)(const heif_context *, heif_item_id, heif_image_handle **);
typedef heif_error_t (*fn_decode_image)(const heif_image_handle *, heif_image **, int, int, const void *);
typedef int (*fn_image_width)(const heif_image *, int);
typedef int (*fn_image_height)(const heif_image *, int);
typedef const uint8_t *(*fn_get_plane)(const heif_image *, int, int *);
typedef void (*fn_image_release)(const heif_image *);
typedef void (*fn_handle_release)(const heif_image_handle *);
typedef void (*fn_context_free)(heif_context *);

static fn_context_alloc p_context_alloc;
static fn_read_from_memory p_read_from_memory;
static fn_get_primary p_get_primary;
static fn_num_thumbnails p_num_thumbnails;
static fn_list_thumbnails p_list_thumbnails;
static fn_get_image_handle p_get_image_handle;
static fn_decode_image p_decode_image;
static fn_image_width p_image_width;
static fn_image_height p_image_height;
static fn_get_plane p_get_plane;
static fn_image_release p_image_release;
static fn_handle_release p_handle_release;
static fn_context_free p_context_free;

static int g_ready = 0;
static pthread_once_t g_once = PTHREAD_ONCE_INIT;

static void load_heif(void) {
    // libheif уже должен лежать в native-каталоге приложения (зависимость AAR).
    void *h = dlopen("libheif_jni.so", RTLD_NOW | RTLD_GLOBAL);
    if (!h) {
        LOGW("dlopen(libheif_jni.so) failed: %s", dlerror());
        return;
    }
#define RESOLVE(sym, var)                                                     \
    do {                                                                     \
        *(void **)(&(var)) = dlsym(h, sym);                                  \
        if (!(var)) {                                                        \
            LOGW("dlsym(%s) failed: %s", sym, dlerror());                    \
            return;                                                          \
        }                                                                    \
    } while (0)
    RESOLVE("heif_context_alloc", p_context_alloc);
    RESOLVE("heif_context_read_from_memory", p_read_from_memory);
    RESOLVE("heif_context_get_primary_image_handle", p_get_primary);
    RESOLVE("heif_image_handle_get_number_of_thumbnails", p_num_thumbnails);
    RESOLVE("heif_image_handle_get_list_of_thumbnail_IDs", p_list_thumbnails);
    RESOLVE("heif_context_get_image_handle", p_get_image_handle);
    RESOLVE("heif_decode_image", p_decode_image);
    RESOLVE("heif_image_get_width", p_image_width);
    RESOLVE("heif_image_get_height", p_image_height);
    RESOLVE("heif_image_get_plane_readonly", p_get_plane);
    RESOLVE("heif_image_release", p_image_release);
    RESOLVE("heif_image_handle_release", p_handle_release);
    RESOLVE("heif_context_free", p_context_free);
#undef RESOLVE
    g_ready = 1;
}

static jobject create_argb_bitmap(JNIEnv *env, int w, int h) {
    jclass bmp_cls = (*env)->FindClass(env, "android/graphics/Bitmap");
    if (!bmp_cls) return NULL;
    jclass cfg_cls = (*env)->FindClass(env, "android/graphics/Bitmap$Config");
    if (!cfg_cls) return NULL;
    jfieldID fid = (*env)->GetStaticFieldID(
        env, cfg_cls, "ARGB_8888", "Landroid/graphics/Bitmap$Config;");
    if (!fid) return NULL;
    jobject cfg = (*env)->GetStaticObjectField(env, cfg_cls, fid);
    if (!cfg) return NULL;
    jmethodID mid = (*env)->GetStaticMethodID(
        env, bmp_cls, "createBitmap",
        "(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;");
    if (!mid) return NULL;
    return (*env)->CallStaticObjectMethod(env, bmp_cls, mid, w, h, cfg);
}

// Возвращает Bitmap со встроенной миниатюрой или NULL, если её нет/не удалось.
JNIEXPORT jobject JNICALL
Java_com_example_slideshow_image_HeifThumbNative_nativeDecodeThumbnail(
    JNIEnv *env, jobject thiz, jbyteArray data) {
    (void)thiz;
    if (!data) return NULL;

    pthread_once(&g_once, load_heif);
    if (!g_ready) return NULL;

    jsize len = (*env)->GetArrayLength(env, data);
    if (len <= 0) return NULL;

    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return NULL;

    heif_context *ctx = NULL;
    heif_image_handle *primary = NULL;
    heif_image *img = NULL;
    jobject result = NULL;

    ctx = p_context_alloc();
    if (ctx) {
        heif_error_t e = p_read_from_memory(ctx, bytes, (size_t)len, NULL);
        if (e.code == 0) {
            e = p_get_primary(ctx, &primary);
        }
        if (e.code == 0 && primary) {
            int n = p_num_thumbnails(primary);
            if (n > 0) {
                heif_item_id ids[8];
                int cap = n < (int)(sizeof(ids) / sizeof(ids[0]))
                              ? n
                              : (int)(sizeof(ids) / sizeof(ids[0]));
                int got = p_list_thumbnails(primary, ids, cap);
                if (got > 0) {
                    // ВАЖНО: heif_image_handle_get_thumbnail() отдаёт картинку
                    // в YCbCr (у неё нет interleaved-плоскости). Поэтому берём
                    // handle миниатюры и декодируем явно в RGB/RGBA — тот же
                    // путь, что и рабочий wrapper toRgba.
                    heif_image_handle *thumb = NULL;
                    e = p_get_image_handle(ctx, ids[0], &thumb);
                    if (e.code == 0 && thumb) {
                        e = p_decode_image(thumb, &img, HEIF_COLORSPACE_RGB,
                                           HEIF_CHROMA_INTERLEAVED_RGBA, NULL);
                    }
                    if (e.code != 0) {
                        img = NULL;
                    }
                    if (thumb) p_handle_release(thumb);
                }
            }
        }
    }

    if (img) {
        int w = p_image_width(img, HEIF_CHANNEL_INTERLEAVED);
        int h = p_image_height(img, HEIF_CHANNEL_INTERLEAVED);
        int stride = 0;
        const uint8_t *plane =
            p_get_plane(img, HEIF_CHANNEL_INTERLEAVED, &stride);
        if (w > 0 && h > 0 && plane && stride >= w * 4) {
            jobject bmp = create_argb_bitmap(env, w, h);
            if (bmp) {
                AndroidBitmapInfo info;
                if (AndroidBitmap_getInfo(env, bmp, &info) ==
                        ANDROID_BITMAP_RESULT_SUCCESS &&
                    info.stride >= (uint32_t)(w * 4)) {
                    void *pixels = NULL;
                    if (AndroidBitmap_lockPixels(env, bmp, &pixels) ==
                            ANDROID_BITMAP_RESULT_SUCCESS) {
                        uint8_t *dst = (uint8_t *)pixels;
                        for (int y = 0; y < h; y++) {
                            memcpy(dst + (size_t)y * info.stride,
                                   plane + (size_t)y * stride, (size_t)w * 4);
                        }
                        AndroidBitmap_unlockPixels(env, bmp);
                        result = bmp;
                    }
                }
            }
        } else {
            LOGW("bad thumb plane w=%d h=%d stride=%d plane=%p", w, h, stride,
                 (const void *)plane);
        }
    }

    if (img) p_image_release(img);
    if (primary) p_handle_release(primary);
    if (ctx) p_context_free(ctx);

    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return result;
}
