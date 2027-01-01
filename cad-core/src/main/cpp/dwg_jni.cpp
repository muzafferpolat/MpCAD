#include <jni.h>
#include <android/log.h>

#include <cmath>
#include <cstdint>
#include <cstring>
#include <string>
#include <sys/stat.h>
#include <vector>

#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
extern "C" {
#include <dwg.h>
#include <dwg_api.h>
}
#endif

#define LOG_TAG "MpCadDwgJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace mpcad::dwg {

/**
 * Status codes mapped 1:1 to Kotlin enum `com.paftacad.cadcore.DwgErrorCode`.
 */
enum class ErrorCode : jint {
  Ok = 0,
  NativeLibraryDisabled = 1,
  UnsupportedVersion = 2,
  FileTooLarge = 3,
  CorruptHeader = 4,
  IoError = 5,
  OutOfMemory = 6,
  ParseFailed = 7,
};

constexpr double kRadToDeg = 180.0 / 3.14159265358979323846;

ErrorCode ValidateMagicHeader(const char* magic, size_t len) {
  if (len < 6 || std::strncmp(magic, "AC10", 4) != 0) {
    return ErrorCode::CorruptHeader;
  }
  // Explicitly guard AC1021 (AutoCAD 2007-2009) and legacy versions < AC1015
  // because their binary encodings require extra compatibility handling.
  if (std::strncmp(magic, "AC1021", 6) == 0 ||
      std::strncmp(magic, "AC1009", 6) == 0 ||
      std::strncmp(magic, "AC1012", 6) == 0 ||
      std::strncmp(magic, "AC1014", 6) == 0) {
    return ErrorCode::UnsupportedVersion;
  }
  const bool isKnownModern =
      std::strncmp(magic, "AC1015", 6) == 0 ||
      std::strncmp(magic, "AC1018", 6) == 0 ||
      std::strncmp(magic, "AC1024", 6) == 0 ||
      std::strncmp(magic, "AC1027", 6) == 0 ||
      std::strncmp(magic, "AC1032", 6) == 0;
  return isKnownModern ? ErrorCode::Ok : ErrorCode::UnsupportedVersion;
}

ErrorCode ReadFileHeader(const char* path, char outMagic[7], int64_t& outFileSize) {
  struct stat st {};
  if (stat(path, &st) != 0) {
    return ErrorCode::IoError;
  }
  outFileSize = static_cast<int64_t>(st.st_size);
  FILE* fp = std::fopen(path, "rb");
  if (!fp) {
    return ErrorCode::IoError;
  }
  size_t read = std::fread(outMagic, 1, 6, fp);
  std::fclose(fp);
  outMagic[6] = '\0';
  if (read < 6) {
    return ErrorCode::CorruptHeader;
  }
  return ErrorCode::Ok;
}

struct SinkMethods {
  jclass cls = nullptr;
  jmethodID onLayer = nullptr;
  jmethodID onLine = nullptr;
  jmethodID onPolyline = nullptr;
  jmethodID onArc = nullptr;
  jmethodID onCircle = nullptr;
  jmethodID onText = nullptr;
  jmethodID onInsert = nullptr;

  bool Resolve(JNIEnv* env, jobject sink) {
    cls = env->GetObjectClass(sink);
    if (!cls) return false;
    onLayer = env->GetMethodID(cls, "onLayer", "(Ljava/lang/String;IZZ)V");
    onLine = env->GetMethodID(cls, "onLine", "(Ljava/lang/String;IDDDD)V");
    onPolyline = env->GetMethodID(cls, "onPolyline", "(Ljava/lang/String;I[DZ)V");
    onArc = env->GetMethodID(cls, "onArc", "(Ljava/lang/String;IDDDDD)V");
    onCircle = env->GetMethodID(cls, "onCircle", "(Ljava/lang/String;IDDD)V");
    onText = env->GetMethodID(cls, "onText", "(Ljava/lang/String;IDDDDLjava/lang/String;)V");
    onInsert = env->GetMethodID(cls, "onInsert", "(Ljava/lang/String;ILjava/lang/String;DDDDD)V");
    return onLayer && onLine && onPolyline && onArc && onCircle && onText && onInsert;
  }
};

/**
 * Isolated LibreDWG C API wrapper. All GPL-3.0 `dwg_*` calls stay strictly inside this function.
 */
ErrorCode ParseWithLibreDwg(JNIEnv* env, const char* filePath, int64_t maxBytes, jobject sinkObj) {
  char magic[7] = {};
  int64_t fileSize = 0;
  ErrorCode headerIo = ReadFileHeader(filePath, magic, fileSize);
  if (headerIo != ErrorCode::Ok) {
    return headerIo;
  }
  if (fileSize > maxBytes) {
    LOGW("DWG file exceeds max direct size (%lld > %lld)", static_cast<long long>(fileSize), static_cast<long long>(maxBytes));
    return ErrorCode::FileTooLarge;
  }
  ErrorCode versionStatus = ValidateMagicHeader(magic, 6);
  if (versionStatus != ErrorCode::Ok) {
    LOGW("Unsupported or corrupt DWG version: %s", magic);
    return versionStatus;
  }

#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
  SinkMethods methods;
  if (!methods.Resolve(env, sinkObj)) {
    return ErrorCode::ParseFailed;
  }

  Dwg_Data dwg{};
  int rc = dwg_read_file(filePath, &dwg);
  if (rc >= DWG_ERR_CRITICAL) {
    LOGE("dwg_read_file failed with critical code 0x%x for version %s", rc, magic);
    dwg_free(&dwg);
    return ErrorCode::ParseFailed;
  }

  const char* defaultLayerCStr = "0";
  for (BITCODE_BL i = 0; i < dwg.num_objects; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if (obj.supertype == DWG_SUPERTYPE_OBJECT && obj.type == DWG_TYPE_LAYER) {
      const Dwg_Object_LAYER* layer = obj.tio.object->tio.LAYER;
      if (layer && layer->name) {
        jstring name = env->NewStringUTF(layer->name);
        jint color = static_cast<jint>(layer->color.index);
        jboolean isVisible = static_cast<jboolean>(layer->off == 0);
        jboolean isFrozen = static_cast<jboolean>(layer->frozen != 0);
        env->CallVoidMethod(sinkObj, methods.onLayer, name, color, isVisible, isFrozen);
        env->DeleteLocalRef(name);
      }
      continue;
    }

    if (obj.supertype != DWG_SUPERTYPE_ENTITY || !obj.tio.entity) continue;
    const Dwg_Object_Entity* ent = obj.tio.entity;
    jint aciColor = static_cast<jint>(ent->color.index);
    jstring layerName = env->NewStringUTF(defaultLayerCStr);

    switch (obj.type) {
      case DWG_TYPE_LINE: {
        const Dwg_Entity_LINE* line = ent->tio.LINE;
        if (line) {
          env->CallVoidMethod(sinkObj, methods.onLine, layerName, aciColor,
                              line->start.x, line->start.y, line->end.x, line->end.y);
        }
        break;
      }
      case DWG_TYPE_LWPOLYLINE: {
        const Dwg_Entity_LWPOLYLINE* pl = ent->tio.LWPOLYLINE;
        if (pl && pl->num_points >= 2 && pl->points) {
          std::vector<jdouble> xy;
          xy.reserve(static_cast<size_t>(pl->num_points) * 2);
          for (BITCODE_BL p = 0; p < pl->num_points; ++p) {
            xy.push_back(pl->points[p].x);
            xy.push_back(pl->points[p].y);
          }
          jdoubleArray arr = env->NewDoubleArray(static_cast<jsize>(xy.size()));
          if (arr) {
            env->SetDoubleArrayRegion(arr, 0, static_cast<jsize>(xy.size()), xy.data());
            jboolean closed = static_cast<jboolean>((pl->flag & 0x200) != 0);
            env->CallVoidMethod(sinkObj, methods.onPolyline, layerName, aciColor, arr, closed);
            env->DeleteLocalRef(arr);
          }
        }
        break;
      }
      case DWG_TYPE_ARC: {
        const Dwg_Entity_ARC* arc = ent->tio.ARC;
        if (arc) {
          env->CallVoidMethod(sinkObj, methods.onArc, layerName, aciColor,
                              arc->center.x, arc->center.y, arc->radius,
                              arc->start_angle * kRadToDeg, arc->end_angle * kRadToDeg);
        }
        break;
      }
      case DWG_TYPE_CIRCLE: {
        const Dwg_Entity_CIRCLE* c = ent->tio.CIRCLE;
        if (c) {
          env->CallVoidMethod(sinkObj, methods.onCircle, layerName, aciColor,
                              c->center.x, c->center.y, c->radius);
        }
        break;
      }
      case DWG_TYPE_TEXT: {
        const Dwg_Entity_TEXT* txt = ent->tio.TEXT;
        if (txt && txt->text_value) {
          jstring val = env->NewStringUTF(txt->text_value);
          env->CallVoidMethod(sinkObj, methods.onText, layerName, aciColor,
                              txt->ins_pt.x, txt->ins_pt.y, txt->height,
                              txt->rotation * kRadToDeg, val);
          env->DeleteLocalRef(val);
        }
        break;
      }
      case DWG_TYPE_INSERT: {
        const Dwg_Entity_INSERT* ins = ent->tio.INSERT;
        if (ins) {
          jstring blk = env->NewStringUTF("INSERT");
          env->CallVoidMethod(sinkObj, methods.onInsert, layerName, aciColor, blk,
                              ins->ins_pt.x, ins->ins_pt.y,
                              ins->scale.x, ins->scale.y, ins->rotation * kRadToDeg);
          env->DeleteLocalRef(blk);
        }
        break;
      }
      default:
        break;
    }
    env->DeleteLocalRef(layerName);
  }

  dwg_free(&dwg);
  return ErrorCode::Ok;
#else
  (void)env;
  (void)sinkObj;
  LOGI("LibreDWG backend disabled at build time; returning NativeLibraryDisabled for %s", magic);
  return ErrorCode::NativeLibraryDisabled;
#endif
}

}  // namespace mpcad::dwg

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_paftacad_cadcore_DwgNativeBridge_nativeIsLibreDwgEnabled(JNIEnv*, jclass) {
#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
  return JNI_TRUE;
#else
  return JNI_FALSE;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_paftacad_cadcore_DwgNativeBridge_nativeGetBackendVersion(JNIEnv* env, jclass) {
#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
  return env->NewStringUTF("LibreDWG C API");
#else
  return env->NewStringUTF("Stub (HAVE_LIBREDWG=0)");
#endif
}

JNIEXPORT jint JNICALL
Java_com_paftacad_cadcore_DwgNativeBridge_nativeInspectHeader(JNIEnv* env, jclass, jbyteArray headerBytes) {
  if (!headerBytes) return static_cast<jint>(mpcad::dwg::ErrorCode::CorruptHeader);
  jsize len = env->GetArrayLength(headerBytes);
  if (len < 6) return static_cast<jint>(mpcad::dwg::ErrorCode::CorruptHeader);
  jbyte buf[8] = {};
  env->GetByteArrayRegion(headerBytes, 0, 6, buf);
  return static_cast<jint>(mpcad::dwg::ValidateMagicHeader(reinterpret_cast<const char*>(buf), 6));
}

JNIEXPORT jint JNICALL
Java_com_paftacad_cadcore_DwgNativeBridge_nativeParseDwgFile(
    JNIEnv* env, jclass, jstring filePath, jlong maxBytes, jobject sink) {
  if (!filePath || !sink) {
    return static_cast<jint>(mpcad::dwg::ErrorCode::IoError);
  }
  const char* pathStr = env->GetStringUTFChars(filePath, nullptr);
  if (!pathStr) {
    return static_cast<jint>(mpcad::dwg::ErrorCode::OutOfMemory);
  }
  mpcad::dwg::ErrorCode code = mpcad::dwg::ParseWithLibreDwg(
      env, pathStr, static_cast<int64_t>(maxBytes), sink);
  env->ReleaseStringUTFChars(filePath, pathStr);
  return static_cast<jint>(code);
}

}  // extern "C"
