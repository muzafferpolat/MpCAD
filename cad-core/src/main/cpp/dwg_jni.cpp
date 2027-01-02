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
constexpr int64_t kDefaultMaxFileSizeBytes = 120LL * 1024LL * 1024LL;  // 120 MB default cap
constexpr int32_t kMaxStreamedEntities = 250000;  // Protects JVM heap on large static sheets

/**
 * Converts a C string to a JVM jstring while replacing invalid UTF-8 bytes so Android CheckJNI
 * does not abort on legacy CAD encodings.
 */
jstring SafeNewJString(JNIEnv* env, const char* input) {
  if (!input || input[0] == '\0') {
    return env->NewStringUTF("");
  }
  std::string clean;
  clean.reserve(std::strlen(input));
  const unsigned char* p = reinterpret_cast<const unsigned char*>(input);
  while (*p != '\0') {
    if (*p < 0x80) {
      clean.push_back(static_cast<char>(*p));
      ++p;
    } else if ((*p & 0xE0) == 0xC0 && (p[1] & 0xC0) == 0x80) {
      clean.push_back(static_cast<char>(p[0]));
      clean.push_back(static_cast<char>(p[1]));
      p += 2;
    } else if ((*p & 0xF0) == 0xE0 && (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80) {
      clean.push_back(static_cast<char>(p[0]));
      clean.push_back(static_cast<char>(p[1]));
      clean.push_back(static_cast<char>(p[2]));
      p += 3;
    } else if ((*p & 0xF8) == 0xF0 && (p[1] & 0xC0) == 0x80 && (p[2] & 0xC0) == 0x80 && (p[3] & 0xC0) == 0x80) {
      clean.push_back(static_cast<char>(p[0]));
      clean.push_back(static_cast<char>(p[1]));
      clean.push_back(static_cast<char>(p[2]));
      clean.push_back(static_cast<char>(p[3]));
      p += 4;
    } else {
      clean.push_back('?');
      ++p;
    }
  }
  return env->NewStringUTF(clean.c_str());
}

#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
const char* ResolveLayerName(const Dwg_Object_Entity* ent) {
  if (ent && ent->layer && ent->layer->obj) {
    const Dwg_Object* layerObj = ent->layer->obj;
    if (layerObj->fixedtype == DWG_TYPE_LAYER &&
        layerObj->tio.object &&
        layerObj->tio.object->tio.LAYER &&
        layerObj->tio.object->tio.LAYER->name &&
        layerObj->tio.object->tio.LAYER->name[0] != '\0') {
      return layerObj->tio.object->tio.LAYER->name;
    }
  }
  return "0";
}

const char* ResolveBlockName(const Dwg_Entity_INSERT* ins) {
  if (ins && ins->block_header && ins->block_header->obj) {
    const Dwg_Object* blkObj = ins->block_header->obj;
    if (blkObj->fixedtype == DWG_TYPE_BLOCK_HEADER &&
        blkObj->tio.object &&
        blkObj->tio.object->tio.BLOCK_HEADER &&
        blkObj->tio.object->tio.BLOCK_HEADER->name &&
        blkObj->tio.object->tio.BLOCK_HEADER->name[0] != '\0') {
      return blkObj->tio.object->tio.BLOCK_HEADER->name;
    }
  }
  return "INSERT";
}
#endif

bool IsExperimentalVersion(const char* magic) {
  return magic && std::strncmp(magic, "AC1021", 6) == 0;
}

ErrorCode ValidateMagicHeader(const char* magic, size_t len) {
  if (len < 6 || std::strncmp(magic, "AC10", 4) != 0) {
    return ErrorCode::CorruptHeader;
  }
  // Legacy pre-R2000 versions remain explicitly rejected; AC1021 is now accepted
  // in experimental/partial load mode.
  if (std::strncmp(magic, "AC1009", 6) == 0 ||
      std::strncmp(magic, "AC1012", 6) == 0 ||
      std::strncmp(magic, "AC1014", 6) == 0) {
    return ErrorCode::UnsupportedVersion;
  }
  const bool isSupported =
      std::strncmp(magic, "AC1015", 6) == 0 ||
      std::strncmp(magic, "AC1018", 6) == 0 ||
      std::strncmp(magic, "AC1021", 6) == 0 ||
      std::strncmp(magic, "AC1024", 6) == 0 ||
      std::strncmp(magic, "AC1027", 6) == 0 ||
      std::strncmp(magic, "AC1032", 6) == 0;
  return isSupported ? ErrorCode::Ok : ErrorCode::UnsupportedVersion;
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
  jmethodID onPolylineWithBulges = nullptr;
  jmethodID onArc = nullptr;
  jmethodID onCircle = nullptr;
  jmethodID onText = nullptr;
  jmethodID onInsert = nullptr;
  jmethodID onSummary = nullptr;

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
    if (!(onLayer && onLine && onPolyline && onArc && onCircle && onText && onInsert)) {
      return false;
    }

    onPolylineWithBulges = env->GetMethodID(cls, "onPolylineWithBulges", "(Ljava/lang/String;I[D[DZ)V");
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
      onPolylineWithBulges = nullptr;
    }
    onSummary = env->GetMethodID(cls, "onSummary", "(IIZ)V");
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
      onSummary = nullptr;
    }
    return true;
  }
};

/**
 * Isolated LibreDWG C API wrapper. All GPL-3.0 `dwg_*` calls stay strictly inside this function.
 * Streams only essential layers & geometry (LINE, LWPOLYLINE+bulge, ARC, CIRCLE, TEXT, MTEXT, INSERT)
 * while counting unsupported/proxy entities without stopping the drawing load.
 */
ErrorCode ParseWithLibreDwg(JNIEnv* env, const char* filePath, int64_t maxBytes, jobject sinkObj) {
  const int64_t effectiveMaxBytes = maxBytes > 0 ? maxBytes : kDefaultMaxFileSizeBytes;
  char magic[7] = {};
  int64_t fileSize = 0;
  ErrorCode headerIo = ReadFileHeader(filePath, magic, fileSize);
  if (headerIo != ErrorCode::Ok) {
    return headerIo;
  }
  if (fileSize > effectiveMaxBytes) {
    LOGW("DWG file exceeds max direct size (%lld > %lld)",
         static_cast<long long>(fileSize),
         static_cast<long long>(effectiveMaxBytes));
    return ErrorCode::FileTooLarge;
  }
  ErrorCode versionStatus = ValidateMagicHeader(magic, 6);
  if (versionStatus != ErrorCode::Ok) {
    LOGW("Unsupported or corrupt DWG version: %s", magic);
    return versionStatus;
  }
  const bool isExperimental = IsExperimentalVersion(magic);

#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
  SinkMethods methods;
  if (!methods.Resolve(env, sinkObj)) {
    return ErrorCode::ParseFailed;
  }

  Dwg_Data dwg{};
  int rc = dwg_read_file(filePath, &dwg);
  const bool hadReadWarnings = (rc != 0);
  if (rc >= DWG_ERR_CRITICAL && dwg.num_objects == 0) {
    LOGE("dwg_read_file failed with critical code 0x%x and 0 objects for version %s", rc, magic);
    dwg_free(&dwg);
    return ErrorCode::ParseFailed;
  }
  if (isExperimental || hadReadWarnings) {
    LOGW("DWG partial/experimental load active for %s (rc=0x%x, objects=%u)",
         magic, rc, static_cast<unsigned>(dwg.num_objects));
  }

  jstring defaultLayerName = env->NewStringUTF("0");
  int32_t streamedEntities = 0;
  int32_t unsupportedSkipped = 0;
  int32_t proxySkipped = 0;
  bool hitMemoryOrJniError = false;

  for (BITCODE_BL i = 0; i < dwg.num_objects; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if (obj.supertype == DWG_SUPERTYPE_OBJECT && obj.fixedtype == DWG_TYPE_LAYER) {
      if (obj.tio.object && obj.tio.object->tio.LAYER) {
        const Dwg_Object_LAYER* layer = obj.tio.object->tio.LAYER;
        if (layer->name) {
          jstring name = SafeNewJString(env, layer->name);
          jint color = static_cast<jint>(layer->color.index);
          jboolean isVisible = static_cast<jboolean>(layer->off == 0);
          jboolean isFrozen = static_cast<jboolean>(layer->frozen != 0);
          env->CallVoidMethod(sinkObj, methods.onLayer, name, color, isVisible, isFrozen);
          env->DeleteLocalRef(name);
          if (env->ExceptionCheck()) {
            env->ExceptionClear();
            hitMemoryOrJniError = true;
            break;
          }
        }
      }
      continue;
    }

    if (obj.supertype != DWG_SUPERTYPE_ENTITY || !obj.tio.entity) continue;

    if (obj.fixedtype == DWG_TYPE_PROXY_ENTITY) {
      ++proxySkipped;
      continue;
    }

    // Filter strictly to required geometry types; count others without halting render.
    switch (obj.fixedtype) {
      case DWG_TYPE_LINE:
      case DWG_TYPE_LWPOLYLINE:
      case DWG_TYPE_ARC:
      case DWG_TYPE_CIRCLE:
      case DWG_TYPE_TEXT:
      case DWG_TYPE_MTEXT:
      case DWG_TYPE_INSERT:
        break;
      default:
        ++unsupportedSkipped;
        continue;
    }

    if (streamedEntities >= kMaxStreamedEntities) {
      ++unsupportedSkipped;
      continue;
    }

    const Dwg_Object_Entity* ent = obj.tio.entity;
    const jint aciColor = static_cast<jint>(ent->color.index);
    const char* rawLayer = ResolveLayerName(ent);
    const bool customLayer = (rawLayer[0] != '0' || rawLayer[1] != '\0');
    jstring layerName = customLayer ? SafeNewJString(env, rawLayer) : defaultLayerName;

    switch (obj.fixedtype) {
      case DWG_TYPE_LINE: {
        const Dwg_Entity_LINE* line = ent->tio.LINE;
        if (line) {
          env->CallVoidMethod(sinkObj, methods.onLine, layerName, aciColor,
                              line->start.x, line->start.y, line->end.x, line->end.y);
          ++streamedEntities;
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
            if (methods.onPolylineWithBulges && pl->bulges && pl->num_bulges > 0) {
              std::vector<jdouble> bulgeVec;
              bulgeVec.reserve(static_cast<size_t>(pl->num_bulges));
              for (BITCODE_BL b = 0; b < pl->num_bulges; ++b) {
                bulgeVec.push_back(pl->bulges[b]);
              }
              jdoubleArray bulgeArr = env->NewDoubleArray(static_cast<jsize>(bulgeVec.size()));
              if (bulgeArr) {
                env->SetDoubleArrayRegion(bulgeArr, 0, static_cast<jsize>(bulgeVec.size()), bulgeVec.data());
                env->CallVoidMethod(sinkObj, methods.onPolylineWithBulges, layerName, aciColor, arr, bulgeArr, closed);
                env->DeleteLocalRef(bulgeArr);
              } else {
                env->CallVoidMethod(sinkObj, methods.onPolyline, layerName, aciColor, arr, closed);
              }
            } else {
              env->CallVoidMethod(sinkObj, methods.onPolyline, layerName, aciColor, arr, closed);
            }
            env->DeleteLocalRef(arr);
            ++streamedEntities;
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
          ++streamedEntities;
        }
        break;
      }
      case DWG_TYPE_CIRCLE: {
        const Dwg_Entity_CIRCLE* c = ent->tio.CIRCLE;
        if (c) {
          env->CallVoidMethod(sinkObj, methods.onCircle, layerName, aciColor,
                              c->center.x, c->center.y, c->radius);
          ++streamedEntities;
        }
        break;
      }
      case DWG_TYPE_TEXT: {
        const Dwg_Entity_TEXT* txt = ent->tio.TEXT;
        if (txt && txt->text_value && txt->text_value[0] != '\0') {
          jstring val = SafeNewJString(env, txt->text_value);
          env->CallVoidMethod(sinkObj, methods.onText, layerName, aciColor,
                              txt->ins_pt.x, txt->ins_pt.y, txt->height,
                              txt->rotation * kRadToDeg, val);
          env->DeleteLocalRef(val);
          ++streamedEntities;
        }
        break;
      }
      case DWG_TYPE_MTEXT: {
        const Dwg_Entity_MTEXT* mtxt = ent->tio.MTEXT;
        if (mtxt && mtxt->text && mtxt->text[0] != '\0') {
          jstring val = SafeNewJString(env, mtxt->text);
          const double rotDeg = std::atan2(mtxt->x_axis_dir.y, mtxt->x_axis_dir.x) * kRadToDeg;
          env->CallVoidMethod(sinkObj, methods.onText, layerName, aciColor,
                              mtxt->ins_pt.x, mtxt->ins_pt.y, mtxt->text_height,
                              rotDeg, val);
          env->DeleteLocalRef(val);
          ++streamedEntities;
        }
        break;
      }
      case DWG_TYPE_INSERT: {
        const Dwg_Entity_INSERT* ins = ent->tio.INSERT;
        if (ins) {
          jstring blk = SafeNewJString(env, ResolveBlockName(ins));
          env->CallVoidMethod(sinkObj, methods.onInsert, layerName, aciColor, blk,
                              ins->ins_pt.x, ins->ins_pt.y,
                              ins->scale.x, ins->scale.y, ins->rotation * kRadToDeg);
          env->DeleteLocalRef(blk);
          ++streamedEntities;
        }
        break;
      }
      default:
        break;
    }

    if (customLayer) {
      env->DeleteLocalRef(layerName);
    }

    if (env->ExceptionCheck()) {
      LOGE("JNI exception while streaming DWG entity %d", streamedEntities);
      env->ExceptionClear();
      hitMemoryOrJniError = true;
      break;
    }
  }

  if (methods.onSummary && !hitMemoryOrJniError) {
    const jboolean partialFlag = static_cast<jboolean>(isExperimental || hadReadWarnings);
    env->CallVoidMethod(sinkObj, methods.onSummary,
                        static_cast<jint>(unsupportedSkipped),
                        static_cast<jint>(proxySkipped),
                        partialFlag);
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
    }
  }

  if (defaultLayerName) {
    env->DeleteLocalRef(defaultLayerName);
  }

  dwg_free(&dwg);
  return hitMemoryOrJniError ? ErrorCode::OutOfMemory : ErrorCode::Ok;
#else
  (void)env;
  (void)sinkObj;
  (void)isExperimental;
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
