#include <jni.h>
#include <android/log.h>

#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <string>
#include <sys/stat.h>
#include <unordered_map>
#include <unordered_set>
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

constexpr double kPi = 3.14159265358979323846;
constexpr double kTwoPi = 2.0 * kPi;
constexpr double kRadToDeg = 180.0 / kPi;
constexpr int64_t kDefaultMaxFileSizeBytes = 120LL * 1024LL * 1024LL;  // 120 MB default cap
constexpr int32_t kMaxStreamedEntities = 250000;  // Core geometry budget
constexpr int32_t kMaxHatchSegments = 80000;      // Separate hatch boundary segment quota
constexpr int32_t kMaxSolidEntities = 40000;      // Separate SOLID fill outline quota

/**
 * Standard Windows-1254 (CP1254 / Turkish) codepoint map for bytes 0x80..0xFF.
 * Ensures legacy AC1015/AC1018 Turkish DWG text and layer names decode cleanly instead of `?`.
 */
constexpr uint16_t kCp1254Table[128] = {
    // 0x80..0x8F
    0x20AC, 0x003F, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021,
    0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x003F, 0x003F, 0x003F,
    // 0x90..0x9F
    0x003F, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014,
    0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x003F, 0x003F, 0x0178,
    // 0xA0..0xAF
    0x00A0, 0x00A1, 0x00A2, 0x00A3, 0x00A4, 0x00A5, 0x00A6, 0x00A7,
    0x00A8, 0x00A9, 0x00AA, 0x00AB, 0x00AC, 0x00AD, 0x00AE, 0x00AF,
    // 0xB0..0xBF
    0x00B0, 0x00B1, 0x00B2, 0x00B3, 0x00B4, 0x00B5, 0x00B6, 0x00B7,
    0x00B8, 0x00B9, 0x00BA, 0x00BB, 0x00BC, 0x00BD, 0x00BE, 0x00BF,
    // 0xC0..0xCF
    0x00C0, 0x00C1, 0x00C2, 0x00C3, 0x00C4, 0x00C5, 0x00C6, 0x00C7,
    0x00C8, 0x00C9, 0x00CA, 0x00CB, 0x00CC, 0x00CD, 0x00CE, 0x00CF,
    // 0xD0..0xDF (0xD0=Ğ, 0xDD=İ, 0xDE=Ş)
    0x011E, 0x00D1, 0x00D2, 0x00D3, 0x00D4, 0x00D5, 0x00D6, 0x00D7,
    0x00D8, 0x00D9, 0x00DA, 0x00DB, 0x00DC, 0x0130, 0x015E, 0x00DF,
    // 0xE0..0xEF
    0x00E0, 0x00E1, 0x00E2, 0x00E3, 0x00E4, 0x00E5, 0x00E6, 0x00E7,
    0x00E8, 0x00E9, 0x00EA, 0x00EB, 0x00EC, 0x00ED, 0x00EE, 0x00EF,
    // 0xF0..0xFF (0xF0=ğ, 0xFD=ı, 0xFE=ş)
    0x011F, 0x00F1, 0x00F2, 0x00F3, 0x00F4, 0x00F5, 0x00F6, 0x00F7,
    0x00F8, 0x00F9, 0x00FA, 0x00FB, 0x00FC, 0x0131, 0x015F, 0x00FF,
};

void AppendCodePointUtf8(std::string& out, uint32_t cp) {
  if (cp == 0 || (cp >= 0xD800 && cp <= 0xDFFF)) {
    out.push_back('?');
  } else if (cp < 0x80) {
    out.push_back(static_cast<char>(cp));
  } else if (cp < 0x800) {
    out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
    out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
  } else if (cp < 0x10000) {
    out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
    out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
    out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
  } else if (cp <= 0x10FFFF) {
    out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
    out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
    out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
    out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
  } else {
    out.push_back('?');
  }
}

/**
 * Decodes raw DWG C strings preferring valid UTF-8 and falling back to Windows-1254 (CP1254)
 * for legacy single-byte Turkish characters so Android CheckJNI never aborts.
 */
std::string DecodeUtf8OrCp1254(const char* input) {
  if (!input || input[0] == '\0') {
    return "";
  }
  const size_t len = std::strlen(input);
  std::string out;
  out.reserve(len + 8);
  const unsigned char* p = reinterpret_cast<const unsigned char*>(input);
  size_t i = 0;

  while (i < len) {
    const unsigned char b0 = p[i];
    if (b0 < 0x80) {
      out.push_back(static_cast<char>(b0));
      ++i;
    } else if ((b0 & 0xE0) == 0xC0 && i + 1 < len && (p[i + 1] & 0xC0) == 0x80 && b0 >= 0xC2) {
      out.push_back(static_cast<char>(b0));
      out.push_back(static_cast<char>(p[i + 1]));
      i += 2;
    } else if ((b0 & 0xF0) == 0xE0 && i + 2 < len &&
               (p[i + 1] & 0xC0) == 0x80 && (p[i + 2] & 0xC0) == 0x80) {
      const uint32_t cp =
          ((static_cast<uint32_t>(b0 & 0x0F)) << 12) |
          ((static_cast<uint32_t>(p[i + 1] & 0x3F)) << 6) |
          static_cast<uint32_t>(p[i + 2] & 0x3F);
      if (cp >= 0x0800 && !(cp >= 0xD800 && cp <= 0xDFFF)) {
        out.push_back(static_cast<char>(b0));
        out.push_back(static_cast<char>(p[i + 1]));
        out.push_back(static_cast<char>(p[i + 2]));
      } else {
        AppendCodePointUtf8(out, kCp1254Table[b0 - 0x80]);
        ++i;
        continue;
      }
      i += 3;
    } else if ((b0 & 0xF8) == 0xF0 && i + 3 < len &&
               (p[i + 1] & 0xC0) == 0x80 && (p[i + 2] & 0xC0) == 0x80 &&
               (p[i + 3] & 0xC0) == 0x80) {
      const uint32_t cp =
          ((static_cast<uint32_t>(b0 & 0x07)) << 18) |
          ((static_cast<uint32_t>(p[i + 1] & 0x3F)) << 12) |
          ((static_cast<uint32_t>(p[i + 2] & 0x3F)) << 6) |
          static_cast<uint32_t>(p[i + 3] & 0x3F);
      if (cp >= 0x10000 && cp <= 0x10FFFF) {
        out.push_back(static_cast<char>(b0));
        out.push_back(static_cast<char>(p[i + 1]));
        out.push_back(static_cast<char>(p[i + 2]));
        out.push_back(static_cast<char>(p[i + 3]));
        i += 4;
      } else {
        AppendCodePointUtf8(out, kCp1254Table[b0 - 0x80]);
        ++i;
      }
    } else {
      // Single-byte legacy CAD character -> decode via CP1254 (Turkish)
      AppendCodePointUtf8(out, kCp1254Table[b0 - 0x80]);
      ++i;
    }
  }
  return out;
}

jstring SafeNewJString(JNIEnv* env, const char* input) {
  std::string decoded = DecodeUtf8OrCp1254(input);
  return env->NewStringUTF(decoded.c_str());
}

jstring SafeNewJString(JNIEnv* env, const std::string& decoded) {
  return env->NewStringUTF(decoded.c_str());
}

#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
std::string ResolveLayerName(
    const Dwg_Data* dwg,
    const Dwg_Object_Entity* ent,
    const std::unordered_map<uint64_t, std::string>& layerByHandle) {
  if (!ent || !ent->layer) {
    return "0";
  }

  // 1. Direct linked object pointer
  if (ent->layer->obj &&
      (ent->layer->obj->fixedtype == DWG_TYPE_LAYER || ent->layer->obj->type == DWG_TYPE_LAYER) &&
      ent->layer->obj->tio.object &&
      ent->layer->obj->tio.object->tio.LAYER &&
      ent->layer->obj->tio.object->tio.LAYER->name &&
      ent->layer->obj->tio.object->tio.LAYER->name[0] != '\0') {
    return DecodeUtf8OrCp1254(ent->layer->obj->tio.object->tio.LAYER->name);
  }

  // 2. Pre-indexed handle lookup (critical for AC1018 when ref->obj is null)
  const uint64_t absRef = static_cast<uint64_t>(ent->layer->absolute_ref);
  if (absRef != 0) {
    auto it = layerByHandle.find(absRef);
    if (it != layerByHandle.end() && !it->second.empty()) {
      return it->second;
    }
    // 3. Fallback LibreDWG handle resolver
    const Dwg_Object* resolved = dwg_resolve_handle(dwg, static_cast<BITCODE_RLL>(absRef));
    if (resolved &&
        (resolved->fixedtype == DWG_TYPE_LAYER || resolved->type == DWG_TYPE_LAYER) &&
        resolved->tio.object &&
        resolved->tio.object->tio.LAYER &&
        resolved->tio.object->tio.LAYER->name &&
        resolved->tio.object->tio.LAYER->name[0] != '\0') {
      return DecodeUtf8OrCp1254(resolved->tio.object->tio.LAYER->name);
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

bool IsFinitePoint(double x, double y) {
  return std::isfinite(x) && std::isfinite(y);
}
#endif

bool IsExperimentalVersion(const char* magic) {
  return magic && std::strncmp(magic, "AC1021", 6) == 0;
}

ErrorCode ValidateMagicHeader(const char* magic, size_t len) {
  if (len < 6 || std::strncmp(magic, "AC10", 4) != 0) {
    return ErrorCode::CorruptHeader;
  }
  // Legacy pre-R2000 versions remain explicitly rejected; AC1021 is accepted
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
  jmethodID onTextEx = nullptr;
  jmethodID onInsert = nullptr;
  jmethodID onHatchSegment = nullptr;
  jmethodID onSolid = nullptr;
  jmethodID onSummary = nullptr;
  jmethodID onExtendedSummary = nullptr;

  jmethodID TryGetMethod(JNIEnv* env, const char* name, const char* sig) {
    jmethodID id = env->GetMethodID(cls, name, sig);
    if (env->ExceptionCheck()) {
      env->ExceptionClear();
      return nullptr;
    }
    return id;
  }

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

    onPolylineWithBulges = TryGetMethod(env, "onPolylineWithBulges", "(Ljava/lang/String;I[D[DZ)V");
    onTextEx = TryGetMethod(env, "onTextEx", "(Ljava/lang/String;IDDDDLjava/lang/String;Z)V");
    onHatchSegment = TryGetMethod(env, "onHatchSegment", "(Ljava/lang/String;IDDDD)V");
    onSolid = TryGetMethod(env, "onSolid", "(Ljava/lang/String;I[D)V");
    onSummary = TryGetMethod(env, "onSummary", "(IIZ)V");
    onExtendedSummary = TryGetMethod(env, "onExtendedSummary", "(IIIIIZ)V");
    return true;
  }
};

/**
 * Isolated LibreDWG C API wrapper. All GPL-3.0 `dwg_*` calls stay strictly inside this function.
 * Reads full LAYER table (object scan + LAYER_CONTROL + dwg_get_layers fallback), decodes legacy
 * Turkish CP1254 text safely, routes HATCH & SOLID to a separate quota-bounded list, and separates
 * unsupported vs proxy counters.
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
  int32_t hatchSegmentsEmitted = 0;
  int32_t solidEntitiesEmitted = 0;
  int32_t hatchSkipped = 0;
  int32_t unsupportedSkipped = 0;
  int32_t proxySkipped = 0;
  bool hitMemoryOrJniError = false;

  // --- Pass 1: Full LAYER table extraction & handle indexing ---
  std::unordered_map<uint64_t, std::string> layerByHandle;
  std::unordered_set<std::string> emittedLayers;
  layerByHandle.reserve(128);
  emittedLayers.reserve(128);

  auto emitLayerStruct = [&](const Dwg_Object_LAYER* layer, uint64_t handleVal) -> bool {
    if (!layer || !layer->name || layer->name[0] == '\0') {
      return true;
    }
    std::string decodedName = DecodeUtf8OrCp1254(layer->name);
    if (decodedName.empty()) {
      return true;
    }
    if (handleVal != 0) {
      layerByHandle[handleVal] = decodedName;
    }
    if (emittedLayers.insert(decodedName).second) {
      jstring jname = SafeNewJString(env, decodedName);
      jint color = static_cast<jint>(layer->color.index);
      jboolean isVisible = static_cast<jboolean>(layer->off == 0);
      jboolean isFrozen = static_cast<jboolean>(layer->frozen != 0);
      env->CallVoidMethod(sinkObj, methods.onLayer, jname, color, isVisible, isFrozen);
      env->DeleteLocalRef(jname);
      if (env->ExceptionCheck()) {
        env->ExceptionClear();
        hitMemoryOrJniError = true;
        return false;
      }
    }
    return true;
  };

  // Pass 1a: scan all objects for LAYER entries regardless of supertype
  for (BITCODE_BL i = 0; i < dwg.num_objects && !hitMemoryOrJniError; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if ((obj.fixedtype == DWG_TYPE_LAYER || obj.type == DWG_TYPE_LAYER) &&
        obj.tio.object && obj.tio.object->tio.LAYER) {
      emitLayerStruct(obj.tio.object->tio.LAYER, static_cast<uint64_t>(obj.handle.value));
    }
  }

  // Pass 1b: walk LAYER_CONTROL table entries (recovers AC1018 entries missed by linear filter)
  for (BITCODE_BL i = 0; i < dwg.num_objects && !hitMemoryOrJniError; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if ((obj.fixedtype == DWG_TYPE_LAYER_CONTROL || obj.type == DWG_TYPE_LAYER_CONTROL) &&
        obj.tio.object && obj.tio.object->tio.LAYER_CONTROL) {
      const Dwg_Object_LAYER_CONTROL* lc = obj.tio.object->tio.LAYER_CONTROL;
      if (lc->entries && lc->num_entries > 0 && lc->num_entries < 65536) {
        for (BITCODE_BL j = 0; j < lc->num_entries && !hitMemoryOrJniError; ++j) {
          const BITCODE_H ref = lc->entries[j];
          if (!ref) continue;
          const Dwg_Object* layerObj = ref->obj;
          if (!layerObj && ref->absolute_ref != 0) {
            layerObj = dwg_resolve_handle(&dwg, ref->absolute_ref);
          }
          if (layerObj && layerObj->tio.object && layerObj->tio.object->tio.LAYER &&
              (layerObj->fixedtype == DWG_TYPE_LAYER || layerObj->type == DWG_TYPE_LAYER)) {
            emitLayerStruct(layerObj->tio.object->tio.LAYER, static_cast<uint64_t>(layerObj->handle.value));
          }
        }
      }
    }
  }

  // Pass 1c: fallback to high-level LibreDWG helper if no layers were found yet
  if (emittedLayers.empty() && !hitMemoryOrJniError) {
    const BITCODE_BL layerCount = dwg_get_layer_count(&dwg);
    if (layerCount > 0 && layerCount < 65536) {
      Dwg_Object_LAYER** layersArr = dwg_get_layers(&dwg);
      if (layersArr) {
        for (BITCODE_BL k = 0; k < layerCount && !hitMemoryOrJniError; ++k) {
          emitLayerStruct(layersArr[k], 0);
        }
        std::free(layersArr);
      }
    }
  }

  LOGI("DWG %s: %zu layers indexed before entity scan", magic, emittedLayers.size());

  // --- Pass 2: Entity streaming with separate HATCH/SOLID quota ---
  for (BITCODE_BL i = 0; i < dwg.num_objects && !hitMemoryOrJniError; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if (obj.supertype != DWG_SUPERTYPE_ENTITY || !obj.tio.entity) continue;

    if (obj.fixedtype == DWG_TYPE_PROXY_ENTITY) {
      ++proxySkipped;
      continue;
    }

    const Dwg_Object_Entity* ent = obj.tio.entity;
    const jint aciColor = static_cast<jint>(ent->color.index);

    // Handle HATCH and SOLID separately so they never consume the 250k core geometry budget
    // or get miscounted inside `unsupportedSkipped`.
    if (obj.fixedtype == DWG_TYPE_HATCH) {
      const Dwg_Entity_HATCH* hatch = ent->tio.HATCH;
      if (!hatch || !methods.onHatchSegment) {
        ++hatchSkipped;
        continue;
      }
      if (!hatch->paths || hatch->num_paths == 0 || hatch->num_paths > 65536) {
        continue;
      }
      std::string resolvedLayer = ResolveLayerName(&dwg, ent, layerByHandle);
      const bool customLayer = (resolvedLayer != "0");
      jstring layerName = customLayer ? SafeNewJString(env, resolvedLayer) : defaultLayerName;

      auto emitHatchSeg = [&](double x1, double y1, double x2, double y2) -> bool {
        if (!IsFinitePoint(x1, y1) || !IsFinitePoint(x2, y2)) return true;
        if (hatchSegmentsEmitted >= kMaxHatchSegments) {
          ++hatchSkipped;
          return false;
        }
        env->CallVoidMethod(sinkObj, methods.onHatchSegment, layerName, aciColor, x1, y1, x2, y2);
        ++hatchSegmentsEmitted;
        return true;
      };

      bool quotaFull = false;
      for (BITCODE_BL p = 0; p < hatch->num_paths && !quotaFull; ++p) {
        const Dwg_HATCH_Path& path = hatch->paths[p];
        const bool isPolylinePath = (path.flag & 2) != 0;
        if (isPolylinePath && path.polyline_paths && path.num_segs_or_paths >= 2 &&
            path.num_segs_or_paths < 65536) {
          const BITCODE_BL count = path.num_segs_or_paths;
          const BITCODE_BL segCount = (path.closed != 0 && count > 2) ? count : (count - 1);
          for (BITCODE_BL s = 0; s < segCount && !quotaFull; ++s) {
            const Dwg_HATCH_PolylinePath& a = path.polyline_paths[s];
            const Dwg_HATCH_PolylinePath& b = path.polyline_paths[(s + 1) % count];
            if (!emitHatchSeg(a.point.x, a.point.y, b.point.x, b.point.y)) {
              quotaFull = true;
            }
          }
        } else if (path.segs && path.num_segs_or_paths > 0 && path.num_segs_or_paths < 65536) {
          for (BITCODE_BL s = 0; s < path.num_segs_or_paths && !quotaFull; ++s) {
            const Dwg_HATCH_PathSeg& seg = path.segs[s];
            if (seg.curve_type == 1) {
              // LINE boundary segment
              if (!emitHatchSeg(seg.first_endpoint.x, seg.first_endpoint.y,
                                seg.second_endpoint.x, seg.second_endpoint.y)) {
                quotaFull = true;
              }
            } else if (seg.curve_type == 2 && seg.radius > 0.0 && std::isfinite(seg.radius)) {
              // CIRCULAR ARC boundary segment (lightweight 8-chord approximation)
              double startRad = seg.start_angle;
              double endRad = seg.end_angle;
              if (!std::isfinite(startRad) || !std::isfinite(endRad)) continue;
              double sweep = (seg.is_ccw != 0) ? (endRad - startRad) : (startRad - endRad);
              while (sweep <= 0.0) sweep += kTwoPi;
              if (sweep > kTwoPi) sweep = kTwoPi;
              if (seg.is_ccw == 0) sweep = -sweep;
              const int steps = 8;
              const double step = sweep / steps;
              double px = seg.center.x + std::cos(startRad) * seg.radius;
              double py = seg.center.y + std::sin(startRad) * seg.radius;
              for (int st = 1; st <= steps && !quotaFull; ++st) {
                const double ang = startRad + step * st;
                const double nx = seg.center.x + std::cos(ang) * seg.radius;
                const double ny = seg.center.y + std::sin(ang) * seg.radius;
                if (!emitHatchSeg(px, py, nx, ny)) {
                  quotaFull = true;
                }
                px = nx;
                py = ny;
              }
            }
          }
        }
      }

      if (customLayer) {
        env->DeleteLocalRef(layerName);
      }
      if (env->ExceptionCheck()) {
        LOGE("JNI exception while streaming DWG hatch");
        env->ExceptionClear();
        hitMemoryOrJniError = true;
        break;
      }
      continue;
    }

    if (obj.fixedtype == DWG_TYPE_SOLID) {
      const Dwg_Entity_SOLID* solid = ent->tio.SOLID;
      if (!solid || !methods.onSolid) {
        ++hatchSkipped;
        continue;
      }
      if (solidEntitiesEmitted >= kMaxSolidEntities) {
        ++hatchSkipped;
        continue;
      }
      if (!IsFinitePoint(solid->corner1.x, solid->corner1.y) ||
          !IsFinitePoint(solid->corner2.x, solid->corner2.y) ||
          !IsFinitePoint(solid->corner3.x, solid->corner3.y) ||
          !IsFinitePoint(solid->corner4.x, solid->corner4.y)) {
        continue;
      }
      // AutoCAD SOLID bowtie vertex ordering -> perimeter order 1, 2, 4, 3
      const jdouble coords[8] = {
          solid->corner1.x, solid->corner1.y,
          solid->corner2.x, solid->corner2.y,
          solid->corner4.x, solid->corner4.y,
          solid->corner3.x, solid->corner3.y,
      };
      jdoubleArray arr = env->NewDoubleArray(8);
      if (arr) {
        env->SetDoubleArrayRegion(arr, 0, 8, coords);
        std::string resolvedLayer = ResolveLayerName(&dwg, ent, layerByHandle);
        const bool customLayer = (resolvedLayer != "0");
        jstring layerName = customLayer ? SafeNewJString(env, resolvedLayer) : defaultLayerName;
        env->CallVoidMethod(sinkObj, methods.onSolid, layerName, aciColor, arr);
        if (customLayer) {
          env->DeleteLocalRef(layerName);
        }
        env->DeleteLocalRef(arr);
        ++solidEntitiesEmitted;
      }
      if (env->ExceptionCheck()) {
        LOGE("JNI exception while streaming DWG solid");
        env->ExceptionClear();
        hitMemoryOrJniError = true;
        break;
      }
      continue;
    }

    // Core geometry filter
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

    std::string resolvedLayer = ResolveLayerName(&dwg, ent, layerByHandle);
    const bool customLayer = (resolvedLayer != "0");
    jstring layerName = customLayer ? SafeNewJString(env, resolvedLayer) : defaultLayerName;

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
          if (methods.onTextEx) {
            env->CallVoidMethod(sinkObj, methods.onTextEx, layerName, aciColor,
                                txt->ins_pt.x, txt->ins_pt.y, txt->height,
                                txt->rotation * kRadToDeg, val, JNI_FALSE);
          } else {
            env->CallVoidMethod(sinkObj, methods.onText, layerName, aciColor,
                                txt->ins_pt.x, txt->ins_pt.y, txt->height,
                                txt->rotation * kRadToDeg, val);
          }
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
          if (methods.onTextEx) {
            env->CallVoidMethod(sinkObj, methods.onTextEx, layerName, aciColor,
                                mtxt->ins_pt.x, mtxt->ins_pt.y, mtxt->text_height,
                                rotDeg, val, JNI_TRUE);
          } else {
            env->CallVoidMethod(sinkObj, methods.onText, layerName, aciColor,
                                mtxt->ins_pt.x, mtxt->ins_pt.y, mtxt->text_height,
                                rotDeg, val);
          }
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

  if (!hitMemoryOrJniError) {
    const jboolean partialFlag = static_cast<jboolean>(isExperimental || hadReadWarnings);
    if (methods.onExtendedSummary) {
      env->CallVoidMethod(sinkObj, methods.onExtendedSummary,
                          static_cast<jint>(unsupportedSkipped),
                          static_cast<jint>(proxySkipped),
                          static_cast<jint>(hatchSegmentsEmitted),
                          static_cast<jint>(solidEntitiesEmitted),
                          static_cast<jint>(hatchSkipped),
                          partialFlag);
    } else if (methods.onSummary) {
      env->CallVoidMethod(sinkObj, methods.onSummary,
                          static_cast<jint>(unsupportedSkipped),
                          static_cast<jint>(proxySkipped),
                          partialFlag);
    }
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
