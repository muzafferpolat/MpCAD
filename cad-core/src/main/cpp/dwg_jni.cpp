#include <jni.h>
#include <android/log.h>
#include <strings.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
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
constexpr int64_t kDefaultMaxFileSizeBytes = 120LL * 1024LL * 1024LL;
constexpr int32_t kMaxStreamedEntities = 250000;
constexpr int32_t kMaxHatchSegments = 80000;
constexpr int32_t kMaxHatchFillLoops = 40000;
constexpr int32_t kMaxSolidEntities = 40000;
constexpr int32_t kMaxInsertDepth = 8;
constexpr int32_t kMaxSingleHatchPathSegs = 20000;
constexpr double kMaxReasonableCoord = 1e8;

// --- Windows-1254 (CP1254 / Turkish) decoder ---
constexpr uint16_t kCp1254Table[128] = {
    0x20AC, 0x003F, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021,
    0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x003F, 0x003F, 0x003F,
    0x003F, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014,
    0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x003F, 0x003F, 0x0178,
    0x00A0, 0x00A1, 0x00A2, 0x00A3, 0x00A4, 0x00A5, 0x00A6, 0x00A7,
    0x00A8, 0x00A9, 0x00AA, 0x00AB, 0x00AC, 0x00AD, 0x00AE, 0x00AF,
    0x00B0, 0x00B1, 0x00B2, 0x00B3, 0x00B4, 0x00B5, 0x00B6, 0x00B7,
    0x00B8, 0x00B9, 0x00BA, 0x00BB, 0x00BC, 0x00BD, 0x00BE, 0x00BF,
    0x00C0, 0x00C1, 0x00C2, 0x00C3, 0x00C4, 0x00C5, 0x00C6, 0x00C7,
    0x00C8, 0x00C9, 0x00CA, 0x00CB, 0x00CC, 0x00CD, 0x00CE, 0x00CF,
    0x011E, 0x00D1, 0x00D2, 0x00D3, 0x00D4, 0x00D5, 0x00D6, 0x00D7,
    0x00D8, 0x00D9, 0x00DA, 0x00DB, 0x00DC, 0x0130, 0x015E, 0x00DF,
    0x00E0, 0x00E1, 0x00E2, 0x00E3, 0x00E4, 0x00E5, 0x00E6, 0x00E7,
    0x00E8, 0x00E9, 0x00EA, 0x00EB, 0x00EC, 0x00ED, 0x00EE, 0x00EF,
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

std::string DecodeUtf8OrCp1254(const char* input) {
  if (!input || input[0] == '\0') return "";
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
        i += 3;
      } else {
        AppendCodePointUtf8(out, kCp1254Table[b0 - 0x80]);
        ++i;
      }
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

// --- 3D affine transform for INSERT / BLOCK_HEADER / OCS extrusion ---
struct Vec3 {
  double x = 0.0;
  double y = 0.0;
  double z = 0.0;
};

struct Mat4 {
  double m[3][4] = {
      {1.0, 0.0, 0.0, 0.0},
      {0.0, 1.0, 0.0, 0.0},
      {0.0, 0.0, 1.0, 0.0},
  };

  static Mat4 Identity() { return Mat4{}; }

  Vec3 TransformPoint(double x, double y, double z = 0.0) const {
    return Vec3{
        m[0][0] * x + m[0][1] * y + m[0][2] * z + m[0][3],
        m[1][0] * x + m[1][1] * y + m[1][2] * z + m[1][3],
        m[2][0] * x + m[2][1] * y + m[2][2] * z + m[2][3],
    };
  }

  Vec3 TransformDir(double x, double y, double z = 0.0) const {
    return Vec3{
        m[0][0] * x + m[0][1] * y + m[0][2] * z,
        m[1][0] * x + m[1][1] * y + m[1][2] * z,
        m[2][0] * x + m[2][1] * y + m[2][2] * z,
    };
  }

  static Mat4 Multiply(const Mat4& a, const Mat4& b) {
    Mat4 r{};
    for (int i = 0; i < 3; ++i) {
      for (int j = 0; j < 3; ++j) {
        r.m[i][j] = a.m[i][0] * b.m[0][j] + a.m[i][1] * b.m[1][j] + a.m[i][2] * b.m[2][j];
      }
      r.m[i][3] = a.m[i][0] * b.m[0][3] + a.m[i][1] * b.m[1][3] + a.m[i][2] * b.m[2][3] + a.m[i][3];
    }
    return r;
  }

  bool IsUniform2DScale(double& outScale) const {
    const double lx = std::hypot(m[0][0], m[1][0]);
    const double ly = std::hypot(m[0][1], m[1][1]);
    const double det2d = m[0][0] * m[1][1] - m[0][1] * m[1][0];
    const double dotXY = m[0][0] * m[0][1] + m[1][0] * m[1][1];
    outScale = lx;
    return det2d > 0.0 && lx > 1e-6 && std::abs(lx - ly) <= lx * 1e-3 && std::abs(dotXY) <= lx * ly * 1e-3;
  }

  double ScaleYMagnitude() const {
    const double ly = std::hypot(m[0][1], m[1][1]);
    return (ly > 1e-6 && std::isfinite(ly)) ? ly : 1.0;
  }

  static Vec3 Cross(const Vec3& a, const Vec3& b) {
    return Vec3{
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x,
    };
  }

  static Vec3 Normalize(const Vec3& v) {
    const double len = std::sqrt(v.x * v.x + v.y * v.y + v.z * v.z);
    if (len < 1e-12 || !std::isfinite(len)) return Vec3{0.0, 0.0, 1.0};
    return Vec3{v.x / len, v.y / len, v.z / len};
  }

  /**
   * AutoCAD Arbitrary Axis Algorithm: builds OCS->WCS transform from extrusion normal.
   */
  static Mat4 FromExtrusion(double ex, double ey, double ez) {
    if (!std::isfinite(ex) || !std::isfinite(ey) || !std::isfinite(ez)) return Identity();
    const double len = std::sqrt(ex * ex + ey * ey + ez * ez);
    if (len < 1e-9) return Identity();
    const Vec3 az{ex / len, ey / len, ez / len};
    if (std::abs(az.x) < 1e-6 && std::abs(az.y) < 1e-6 && std::abs(az.z - 1.0) < 1e-6) {
      return Identity();
    }
    const double kThreshold = 1.0 / 64.0;
    const Vec3 ref = (std::abs(az.x) < kThreshold && std::abs(az.y) < kThreshold)
                         ? Vec3{0.0, 1.0, 0.0}
                         : Vec3{0.0, 0.0, 1.0};
    const Vec3 ax = Normalize(Cross(ref, az));
    const Vec3 ay = Normalize(Cross(az, ax));
    Mat4 r{};
    r.m[0][0] = ax.x; r.m[0][1] = ay.x; r.m[0][2] = az.x; r.m[0][3] = 0.0;
    r.m[1][0] = ax.y; r.m[1][1] = ay.y; r.m[1][2] = az.y; r.m[1][3] = 0.0;
    r.m[2][0] = ax.z; r.m[2][1] = ay.z; r.m[2][2] = az.z; r.m[2][3] = 0.0;
    return r;
  }

  static Mat4 FromInsert(
      const Vec3& insPt,
      const Vec3& scale,
      double rotRad,
      const Vec3& extrusion,
      const Vec3& basePt) {
    const double sx = (std::isfinite(scale.x) && std::abs(scale.x) > 1e-9) ? scale.x : 1.0;
    const double sy = (std::isfinite(scale.y) && std::abs(scale.y) > 1e-9) ? scale.y : 1.0;
    const double sz = (std::isfinite(scale.z) && std::abs(scale.z) > 1e-9) ? scale.z : 1.0;
    const double r = std::isfinite(rotRad) ? rotRad : 0.0;
    const double c = std::cos(r);
    const double s = std::sin(r);

    // Local: T(insPt) * Rz(rot) * S(scale) * T(-basePt)
    Mat4 local{};
    local.m[0][0] = c * sx;
    local.m[0][1] = -s * sy;
    local.m[0][2] = 0.0;
    local.m[1][0] = s * sx;
    local.m[1][1] = c * sy;
    local.m[1][2] = 0.0;
    local.m[2][0] = 0.0;
    local.m[2][1] = 0.0;
    local.m[2][2] = sz;

    local.m[0][3] = insPt.x - (local.m[0][0] * basePt.x + local.m[0][1] * basePt.y);
    local.m[1][3] = insPt.y - (local.m[1][0] * basePt.x + local.m[1][1] * basePt.y);
    local.m[2][3] = insPt.z - local.m[2][2] * basePt.z;

    const Mat4 ocs = FromExtrusion(extrusion.x, extrusion.y, extrusion.z);
    return Multiply(ocs, local);
  }
};

inline bool IsReasonablePoint(double x, double y) {
  return std::isfinite(x) && std::isfinite(y) &&
         std::abs(x) < kMaxReasonableCoord && std::abs(y) < kMaxReasonableCoord;
}

bool IsExperimentalVersion(const char* magic) {
  return magic && std::strncmp(magic, "AC1021", 6) == 0;
}

ErrorCode ValidateMagicHeader(const char* magic, size_t len) {
  if (len < 6 || std::strncmp(magic, "AC10", 4) != 0) {
    return ErrorCode::CorruptHeader;
  }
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
  if (stat(path, &st) != 0) return ErrorCode::IoError;
  outFileSize = static_cast<int64_t>(st.st_size);
  FILE* fp = std::fopen(path, "rb");
  if (!fp) return ErrorCode::IoError;
  size_t read = std::fread(outMagic, 1, 6, fp);
  std::fclose(fp);
  outMagic[6] = '\0';
  return (read < 6) ? ErrorCode::CorruptHeader : ErrorCode::Ok;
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
  jmethodID onTextStyled = nullptr;
  jmethodID onInsert = nullptr;
  jmethodID onHatchSegment = nullptr;
  jmethodID onHatchBoundary = nullptr;
  jmethodID onHatchBoundaryEx = nullptr;
  jmethodID onSolid = nullptr;
  jmethodID onHeaderInfo = nullptr;
  jmethodID onDiagnosticSummary = nullptr;
  jmethodID onSkipBreakdown = nullptr;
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
    onTextStyled = TryGetMethod(env, "onTextStyled", "(Ljava/lang/String;IDDDDLjava/lang/String;ZDIIID)V");
    onHatchSegment = TryGetMethod(env, "onHatchSegment", "(Ljava/lang/String;IDDDD)V");
    onHatchBoundary = TryGetMethod(env, "onHatchBoundary", "(Ljava/lang/String;I[DZLjava/lang/String;DDZ)V");
    onHatchBoundaryEx = TryGetMethod(env, "onHatchBoundaryEx", "(Ljava/lang/String;I[DZLjava/lang/String;DDZZ)V");
    onSolid = TryGetMethod(env, "onSolid", "(Ljava/lang/String;I[D)V");
    onHeaderInfo = TryGetMethod(env, "onHeaderInfo", "(IDDDDZ)V");
    onDiagnosticSummary = TryGetMethod(env, "onDiagnosticSummary", "(Ljava/lang/String;I)V");
    onSkipBreakdown = TryGetMethod(env, "onSkipBreakdown", "(IIIIIIIII)V");
    onSummary = TryGetMethod(env, "onSummary", "(IIZ)V");
    onExtendedSummary = TryGetMethod(env, "onExtendedSummary", "(IIIIIZ)V");
    return true;
  }
};

#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG

struct DiagnosticCounters {
  int32_t blockHeaders = 0;
  int32_t blocksWithEntities = 0;
  int32_t blocksEmpty = 0;
  int32_t insertsSeen = 0;
  int32_t blocksExpanded = 0;
  int32_t anonBlocksExpanded = 0;
  int32_t blocksSkippedMissingHeader = 0;
  int32_t blocksSkippedEmpty = 0;
  int32_t blocksSkippedMaxDepth = 0;
  int32_t blocksSkippedCycle = 0;
  int32_t dimensionsSeen = 0;
  int32_t dimensionsExpanded = 0;
  int32_t leadersSeen = 0;
  int32_t polyline2dSeen = 0;
  int32_t vertexSkipped = 0;
  int32_t ellipsesSeen = 0;
  int32_t attribsSeen = 0;
  int32_t mtextInBlocksEmitted = 0;
  int32_t attdefsSkipped = 0;
  int32_t splinesSkipped = 0;
  int32_t hatchesSeen = 0;
  int32_t hatchSolidSeen = 0;
  int32_t hatchPatternSeen = 0;
  int32_t hatchGradientSeen = 0;
  int32_t hatchWithDefLines = 0;
  int32_t hatchNoDefLines = 0;
  int32_t hatchHoleLoops = 0;
  int32_t hatchEmptyPaths = 0;
  int32_t hatchPolyPaths = 0;
  int32_t hatchEdgePaths = 0;
  int32_t hatchLoopsEmitted = 0;
  int32_t hatchSolidLoopsEmitted = 0;
  int32_t hatchCurveLine = 0;
  int32_t hatchCurveArc = 0;
  int32_t hatchCurveEllipse = 0;
  int32_t hatchCurveSpline = 0;
  int32_t hatchCurveUnknown = 0;
  int32_t hatchSplineFallback = 0;
  int32_t hatchSkippedEmpty = 0;
  int32_t hatchSkippedSpline = 0;
  int32_t hatchSkippedBounds = 0;
  int32_t hatchSkippedQuota = 0;
  int32_t solidsSeen = 0;
  int32_t tracesSeen = 0;
  int32_t faces3dSeen = 0;
  int32_t proxySkipped = 0;
  int32_t quotaSkipped = 0;
  int32_t unsupportedSkipped = 0;
  int32_t hatchSegmentsEmitted = 0;
  int32_t solidEntitiesEmitted = 0;
  int32_t hatchSkipped = 0;
  int32_t streamedEntities = 0;
  std::unordered_map<std::string, int32_t> otherTypeCounts;
  std::unordered_map<std::string, int32_t> hatchPatternCounts;
  std::vector<std::string> blockNameSamples;

  static std::string FormatTopCounts(const std::unordered_map<std::string, int32_t>& map, size_t limit) {
    if (map.empty()) return "-";
    std::vector<std::pair<std::string, int32_t>> items(map.begin(), map.end());
    std::sort(items.begin(), items.end(), [](const auto& a, const auto& b) {
      return a.second > b.second;
    });
    if (items.size() > limit) items.resize(limit);
    std::string out;
    for (size_t i = 0; i < items.size(); ++i) {
      if (i > 0) out += ',';
      char buf[96];
      std::snprintf(buf, sizeof(buf), "%s:%d", items[i].first.c_str(), items[i].second);
      out += buf;
    }
    return out;
  }

  std::string FormatSummary() const {
    const std::string topOth = FormatTopCounts(otherTypeCounts, 3);
    char buf[512];
    std::snprintf(
        buf,
        sizeof(buf),
        "blk=%d(dolu:%d,anon:%d) exp=%d ins=%d bAtla(hdr:%d,bos:%d,der:%d,dng:%d) att=%d bmtx=%d dim=%d/%d htc=%d(kat:%d,des:%d,splOk:%d,splAtla:%d,bos:%d,snr:%d,kota:%d,loop:%d) sld=%d trc=%d qsk=%d prx=%d oth=%d[%s]",
        blockHeaders, blocksWithEntities, anonBlocksExpanded, blocksExpanded, insertsSeen,
        blocksSkippedMissingHeader, blocksSkippedEmpty, blocksSkippedMaxDepth, blocksSkippedCycle,
        attribsSeen, mtextInBlocksEmitted, dimensionsExpanded, dimensionsSeen,
        hatchesSeen, hatchSolidSeen, hatchPatternSeen, hatchSplineFallback, hatchSkippedSpline,
        hatchSkippedEmpty, hatchSkippedBounds, hatchSkippedQuota, hatchLoopsEmitted,
        solidEntitiesEmitted, tracesSeen + faces3dSeen, quotaSkipped,
        proxySkipped, unsupportedSkipped, topOth.c_str());
    return std::string(buf);
  }
};

std::string GetObjectTypeLabel(const Dwg_Object* obj) {
  if (!obj) return "NULL";
  if (obj->dxfname && obj->dxfname[0] != '\0') return std::string(obj->dxfname);
  if (obj->name && obj->name[0] != '\0') return std::string(obj->name);
  char buf[32];
  std::snprintf(buf, sizeof(buf), "TYPE_%d", static_cast<int>(obj->fixedtype));
  return std::string(buf);
}

std::string ToUpperAscii(std::string s) {
  for (char& ch : s) {
    if (ch >= 'a' && ch <= 'z') ch = static_cast<char>(ch - 'a' + 'A');
  }
  return s;
}

std::string ResolveLayerName(
    const Dwg_Data* dwg,
    const Dwg_Object_Entity* ent,
    const std::unordered_map<uint64_t, std::string>& layerByHandle) {
  if (!ent || !ent->layer) return "0";
  if (ent->layer->obj &&
      (ent->layer->obj->fixedtype == DWG_TYPE_LAYER || ent->layer->obj->type == DWG_TYPE_LAYER) &&
      ent->layer->obj->tio.object &&
      ent->layer->obj->tio.object->tio.LAYER &&
      ent->layer->obj->tio.object->tio.LAYER->name &&
      ent->layer->obj->tio.object->tio.LAYER->name[0] != '\0') {
    return DecodeUtf8OrCp1254(ent->layer->obj->tio.object->tio.LAYER->name);
  }
  const uint64_t absRef = static_cast<uint64_t>(ent->layer->absolute_ref);
  if (absRef != 0) {
    auto it = layerByHandle.find(absRef);
    if (it != layerByHandle.end() && !it->second.empty()) return it->second;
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

const char* ResolveBlockNameFromObj(const Dwg_Object* blkObj) {
  if (blkObj &&
      (blkObj->fixedtype == DWG_TYPE_BLOCK_HEADER || blkObj->type == DWG_TYPE_BLOCK_HEADER) &&
      blkObj->tio.object &&
      blkObj->tio.object->tio.BLOCK_HEADER &&
      blkObj->tio.object->tio.BLOCK_HEADER->name &&
      blkObj->tio.object->tio.BLOCK_HEADER->name[0] != '\0') {
    return blkObj->tio.object->tio.BLOCK_HEADER->name;
  }
  return "INSERT";
}

struct ParseContext {
  JNIEnv* env = nullptr;
  jobject sinkObj = nullptr;
  const SinkMethods* methods = nullptr;
  Dwg_Data* dwg = nullptr;
  jstring defaultLayerName = nullptr;
  const std::unordered_map<uint64_t, std::string>* layerByHandle = nullptr;
  const std::unordered_map<uint64_t, const Dwg_Object*>* blockByHandle = nullptr;
  const std::unordered_map<uint64_t, std::vector<const Dwg_Object*>>* entitiesByOwner = nullptr;
  DiagnosticCounters diag{};
  double maxHatchSegLen = 0.0;
  bool hitMemoryOrJniError = false;
  std::vector<uint64_t> activeBlockStack;
  std::unordered_set<uint64_t> emittedAttribs;

  jstring AllocLayerString(const std::string& name) {
    if (name == "0" || name.empty()) return defaultLayerName;
    return SafeNewJString(env, name);
  }

  void ReleaseLayerString(jstring s) {
    if (s && s != defaultLayerName) env->DeleteLocalRef(s);
  }

  bool CheckJniError(const char* where) {
    if (env->ExceptionCheck()) {
      LOGE("JNI exception in %s", where);
      env->ExceptionClear();
      hitMemoryOrJniError = true;
      return true;
    }
    return false;
  }

  void EmitPolyline(jstring layerName, jint color, const std::vector<jdouble>& xy,
                    const std::vector<jdouble>& bulges, jboolean closed) {
    if (xy.size() < 4) return;
    if (diag.streamedEntities >= kMaxStreamedEntities) {
      ++diag.quotaSkipped;
      return;
    }
    jdoubleArray arr = env->NewDoubleArray(static_cast<jsize>(xy.size()));
    if (!arr) return;
    env->SetDoubleArrayRegion(arr, 0, static_cast<jsize>(xy.size()), xy.data());
    bool hasBulge = false;
    for (jdouble b : bulges) {
      if (std::isfinite(b) && std::abs(b) > 1e-6) { hasBulge = true; break; }
    }
    if (methods->onPolylineWithBulges && hasBulge && !bulges.empty()) {
      jdoubleArray bArr = env->NewDoubleArray(static_cast<jsize>(bulges.size()));
      if (bArr) {
        env->SetDoubleArrayRegion(bArr, 0, static_cast<jsize>(bulges.size()), bulges.data());
        env->CallVoidMethod(sinkObj, methods->onPolylineWithBulges, layerName, color, arr, bArr, closed);
        env->DeleteLocalRef(bArr);
      } else {
        env->CallVoidMethod(sinkObj, methods->onPolyline, layerName, color, arr, closed);
      }
    } else {
      env->CallVoidMethod(sinkObj, methods->onPolyline, layerName, color, arr, closed);
    }
    env->DeleteLocalRef(arr);
    ++diag.streamedEntities;
  }

  void EmitTextStyledInternal(
      jstring layerName, jint color,
      const Vec3& pos, double height, double rotDeg,
      const char* rawText, jboolean isMText,
      double widthFactor, jint horizAlign, jint vertAlign,
      jint attachment, double rectWidth) {
    if (!rawText || rawText[0] == '\0' || !IsReasonablePoint(pos.x, pos.y)) return;
    if (diag.streamedEntities >= kMaxStreamedEntities) {
      ++diag.quotaSkipped;
      return;
    }
    jstring val = SafeNewJString(env, rawText);
    const double safeH = (std::isfinite(height) && height > 0.001) ? height : 10.0;
    const double safeRot = std::isfinite(rotDeg) ? rotDeg : 0.0;
    const double safeWf = (std::isfinite(widthFactor) && widthFactor > 0.05) ? widthFactor : 1.0;
    const double safeRectW = (std::isfinite(rectWidth) && rectWidth > 0.0) ? rectWidth : 0.0;
    if (methods->onTextStyled) {
      env->CallVoidMethod(sinkObj, methods->onTextStyled, layerName, color,
                          pos.x, pos.y, safeH, safeRot, val, isMText,
                          safeWf, horizAlign, vertAlign, attachment, safeRectW);
    } else if (methods->onTextEx) {
      env->CallVoidMethod(sinkObj, methods->onTextEx, layerName, color,
                          pos.x, pos.y, safeH, safeRot, val, isMText);
    } else {
      env->CallVoidMethod(sinkObj, methods->onText, layerName, color,
                          pos.x, pos.y, safeH, safeRot, val);
    }
    env->DeleteLocalRef(val);
    ++diag.streamedEntities;
  }

  bool EmitHatchSegTransformed(
      jstring layerName, jint color, const Mat4& xform,
      double x1, double y1, double x2, double y2) {
    const Vec3 a = xform.TransformPoint(x1, y1, 0.0);
    const Vec3 b = xform.TransformPoint(x2, y2, 0.0);
    if (!IsReasonablePoint(a.x, a.y) || !IsReasonablePoint(b.x, b.y)) {
      ++diag.hatchSkipped;
      ++diag.hatchSkippedBounds;
      return true;
    }
    if (maxHatchSegLen > 1.0) {
      const double dx = b.x - a.x;
      const double dy = b.y - a.y;
      if (dx * dx + dy * dy > maxHatchSegLen * maxHatchSegLen) {
        ++diag.hatchSkipped;
        ++diag.hatchSkippedBounds;
        return true;
      }
    }
    if (diag.hatchSegmentsEmitted >= kMaxHatchSegments) {
      ++diag.hatchSkipped;
      ++diag.hatchSkippedQuota;
      return false;
    }
    env->CallVoidMethod(sinkObj, methods->onHatchSegment, layerName, color, a.x, a.y, b.x, b.y);
    ++diag.hatchSegmentsEmitted;
    return true;
  }

  bool EmitHatchBoundaryLoop(
      jstring layerName, jint color, const std::vector<Vec3>& loopPts,
      bool isSolidFill, const std::string& patternName,
      double angleDeg, double scale, bool isDouble, bool hasSplineBoundary) {
    if (loopPts.size() < 3) return false;
    if (!methods->onHatchBoundary && !methods->onHatchBoundaryEx) return false;
    if (diag.hatchLoopsEmitted >= kMaxHatchFillLoops) {
      ++diag.hatchSkipped;
      ++diag.hatchSkippedQuota;
      return false;
    }
    // Stride-downsample extremely dense boundary loops so GPU triangulation stays fast
    const size_t maxVerts = 256;
    const size_t step = (loopPts.size() > maxVerts) ? ((loopPts.size() + maxVerts - 1) / maxVerts) : 1;
    std::vector<jdouble> coords;
    coords.reserve((loopPts.size() / step + 1) * 2);
    for (size_t i = 0; i < loopPts.size(); i += step) {
      const Vec3& p = loopPts[i];
      if (!IsReasonablePoint(p.x, p.y)) {
        ++diag.hatchSkipped;
        ++diag.hatchSkippedBounds;
        return false;
      }
      if (maxHatchSegLen > 1.0 && !coords.empty()) {
        const double dx = p.x - coords[coords.size() - 2];
        const double dy = p.y - coords[coords.size() - 1];
        if (dx * dx + dy * dy > maxHatchSegLen * maxHatchSegLen) {
          ++diag.hatchSkipped;
          ++diag.hatchSkippedBounds;
          return false;
        }
      }
      coords.push_back(p.x);
      coords.push_back(p.y);
    }
    if (coords.size() < 6) {
      ++diag.hatchSkipped;
      ++diag.hatchSkippedEmpty;
      return false;
    }
    jdoubleArray arr = env->NewDoubleArray(static_cast<jsize>(coords.size()));
    if (!arr) return false;
    env->SetDoubleArrayRegion(arr, 0, static_cast<jsize>(coords.size()), coords.data());
    jstring jPat = SafeNewJString(env, patternName);
    const double safeAngle = std::isfinite(angleDeg) ? angleDeg : 0.0;
    const double safeScale = (std::isfinite(scale) && scale > 0.0) ? scale : 0.0;
    if (methods->onHatchBoundaryEx) {
      env->CallVoidMethod(sinkObj, methods->onHatchBoundaryEx, layerName, color, arr,
                          static_cast<jboolean>(isSolidFill), jPat, safeAngle, safeScale,
                          static_cast<jboolean>(isDouble), static_cast<jboolean>(hasSplineBoundary));
    } else {
      env->CallVoidMethod(sinkObj, methods->onHatchBoundary, layerName, color, arr,
                          static_cast<jboolean>(isSolidFill), jPat, safeAngle, safeScale,
                          static_cast<jboolean>(isDouble));
    }
    env->DeleteLocalRef(jPat);
    env->DeleteLocalRef(arr);
    ++diag.hatchLoopsEmitted;
    if (hasSplineBoundary) {
      ++diag.hatchSplineFallback;
    }
    if (isSolidFill) {
      ++diag.hatchSolidLoopsEmitted;
      ++diag.solidEntitiesEmitted;
    }
    return true;
  }

  void EmitSolidQuad(jstring layerName, jint color, const Mat4& xform,
                     const Vec3& p1, const Vec3& p2, const Vec3& p3, const Vec3& p4) {
    if (!methods->onSolid || diag.solidEntitiesEmitted >= kMaxSolidEntities) {
      ++diag.hatchSkipped;
      ++diag.hatchSkippedQuota;
      return;
    }
    const Vec3 c1 = xform.TransformPoint(p1.x, p1.y, p1.z);
    const Vec3 c2 = xform.TransformPoint(p2.x, p2.y, p2.z);
    const Vec3 c3 = xform.TransformPoint(p3.x, p3.y, p3.z);
    const Vec3 c4 = xform.TransformPoint(p4.x, p4.y, p4.z);
    if (!IsReasonablePoint(c1.x, c1.y) || !IsReasonablePoint(c2.x, c2.y) ||
        !IsReasonablePoint(c3.x, c3.y) || !IsReasonablePoint(c4.x, c4.y)) {
      ++diag.hatchSkipped;
      return;
    }
    // AutoCAD SOLID/TRACE order is bowtie (c1, c2, c4, c3)
    const jdouble coords[8] = {c1.x, c1.y, c2.x, c2.y, c4.x, c4.y, c3.x, c3.y};
    jdoubleArray arr = env->NewDoubleArray(8);
    if (arr) {
      env->SetDoubleArrayRegion(arr, 0, 8, coords);
      env->CallVoidMethod(sinkObj, methods->onSolid, layerName, color, arr);
      env->DeleteLocalRef(arr);
      ++diag.solidEntitiesEmitted;
    }
  }

  const Dwg_Object* ResolveBlockRef(const BITCODE_H ref) const {
    if (!ref) return nullptr;
    if (ref->obj &&
        (ref->obj->fixedtype == DWG_TYPE_BLOCK_HEADER || ref->obj->type == DWG_TYPE_BLOCK_HEADER)) {
      return ref->obj;
    }
    const uint64_t h = static_cast<uint64_t>(ref->absolute_ref);
    if (h != 0) {
      auto it = blockByHandle->find(h);
      if (it != blockByHandle->end()) return it->second;
      const Dwg_Object* res = dwg_resolve_handle(dwg, ref->absolute_ref);
      if (res && (res->fixedtype == DWG_TYPE_BLOCK_HEADER || res->type == DWG_TYPE_BLOCK_HEADER)) {
        return res;
      }
    }
    return nullptr;
  }

  std::vector<const Dwg_Object*> CollectBlockChildren(const Dwg_Object* blkObj) const {
    std::vector<const Dwg_Object*> children;
    if (!blkObj) return children;
    const uint64_t h = static_cast<uint64_t>(blkObj->handle.value);
    auto it = entitiesByOwner->find(h);
    if (it != entitiesByOwner->end() && !it->second.empty()) {
      return it->second;
    }
    // Fallback for AC1018 anonymous (*U*/*D*) or damaged ownerhandle blocks via LibreDWG linked list
    const Dwg_Object* child = get_first_owned_entity(blkObj);
    int32_t guard = 0;
    std::unordered_set<const Dwg_Object*> seen;
    while (child && guard++ < 65536) {
      if (!seen.insert(child).second) break;
      children.push_back(child);
      child = get_next_owned_entity(blkObj, child);
    }
    return children;
  }

  static bool IsAnonymousBlockName(const char* name) {
    return name && name[0] == '*';
  }

  bool ExpandBlock(
      const Dwg_Object* blkObj,
      const Mat4& xform,
      const std::string& parentLayer,
      jint parentColor,
      int depth) {
    if (!blkObj || hitMemoryOrJniError) return false;
    if (depth >= kMaxInsertDepth) {
      ++diag.blocksSkippedMaxDepth;
      return false;
    }
    const uint64_t h = static_cast<uint64_t>(blkObj->handle.value);
    if (h != 0 && std::find(activeBlockStack.begin(), activeBlockStack.end(), h) != activeBlockStack.end()) {
      ++diag.blocksSkippedCycle;
      return false;  // Break recursive block cycles
    }
    const std::vector<const Dwg_Object*> children = CollectBlockChildren(blkObj);
    if (children.empty()) {
      ++diag.blocksSkippedEmpty;
      return false;
    }

    const char* bname = ResolveBlockNameFromObj(blkObj);
    if (IsAnonymousBlockName(bname)) {
      ++diag.anonBlocksExpanded;
    }
    activeBlockStack.push_back(h);
    for (const Dwg_Object* child : children) {
      if (hitMemoryOrJniError) break;
      ProcessEntity(child, xform, parentLayer, parentColor, depth + 1);
    }
    activeBlockStack.pop_back();
    return true;
  }

  void EmitDimensionBlock(const BITCODE_H dimBlockRef, const Mat4& xform,
                          const std::string& layer, jint color, int depth) {
    ++diag.dimensionsSeen;
    const Dwg_Object* dimBlk = ResolveBlockRef(dimBlockRef);
    if (!dimBlk) {
      ++diag.blocksSkippedMissingHeader;
      return;
    }
    if (ExpandBlock(dimBlk, xform, layer, color, depth)) {
      ++diag.dimensionsExpanded;
    }
  }

  void ProcessEntity(
      const Dwg_Object* obj,
      const Mat4& xform,
      const std::string& parentLayer,
      jint parentColor,
      int depth) {
    if (!obj || obj->supertype != DWG_SUPERTYPE_ENTITY || !obj->tio.entity || hitMemoryOrJniError) {
      return;
    }
    const Dwg_Object_Entity* ent = obj->tio.entity;

    if (obj->fixedtype == DWG_TYPE_PROXY_ENTITY) {
      ++diag.proxySkipped;
      return;
    }

    // AutoCAD layer "0" and color 0 (BYBLOCK) inherit enclosing INSERT properties
    std::string rawLayer = ResolveLayerName(dwg, ent, *layerByHandle);
    const std::string effectiveLayer = (rawLayer == "0" && !parentLayer.empty() && parentLayer != "0")
                                           ? parentLayer
                                           : rawLayer;
    jint aciColor = static_cast<jint>(ent->color.index);
    if (aciColor == 0 && parentColor > 0) aciColor = parentColor;

    // Handle sub-entities & non-rendered markers without polluting unsupportedSkipped
    switch (obj->fixedtype) {
      case DWG_TYPE_VERTEX_2D:
      case DWG_TYPE_VERTEX_3D:
      case DWG_TYPE_VERTEX_MESH:
      case DWG_TYPE_VERTEX_PFACE:
      case DWG_TYPE_SEQEND:
        ++diag.vertexSkipped;
        return;
      case DWG_TYPE_ATTDEF:
        ++diag.attdefsSkipped;
        return;
      case DWG_TYPE_SPLINE:
        ++diag.splinesSkipped;
        return;
      default:
        break;
    }

    // Expand INSERT recursively using full affine transform (ins_pt, scale, rotation, extrusion, base_pt)
    if (obj->fixedtype == DWG_TYPE_INSERT) {
      const Dwg_Entity_INSERT* ins = ent->tio.INSERT;
      if (!ins) return;
      ++diag.insertsSeen;

      const Dwg_Object* blkObj = ResolveBlockRef(ins->block_header);
      Vec3 basePt{0.0, 0.0, 0.0};
      if (blkObj && blkObj->tio.object && blkObj->tio.object->tio.BLOCK_HEADER) {
        const auto* bh = blkObj->tio.object->tio.BLOCK_HEADER;
        if (std::isfinite(bh->base_pt.x) && std::isfinite(bh->base_pt.y)) {
          basePt = Vec3{bh->base_pt.x, bh->base_pt.y, std::isfinite(bh->base_pt.z) ? bh->base_pt.z : 0.0};
        }
      }

      const Vec3 insPt{ins->ins_pt.x, ins->ins_pt.y, std::isfinite(ins->ins_pt.z) ? ins->ins_pt.z : 0.0};
      const Vec3 scale{ins->scale.x, ins->scale.y, std::isfinite(ins->scale.z) ? ins->scale.z : 1.0};
      const Vec3 extr{ins->extrusion.x, ins->extrusion.y, ins->extrusion.z};
      const Mat4 localXform = Mat4::FromInsert(insPt, scale, ins->rotation, extr, basePt);
      const Mat4 combined = Mat4::Multiply(xform, localXform);

      // Expand block contents recursively (maxDepth=8, including anonymous *U*/*D* blocks)
      bool expanded = false;
      if (!blkObj) {
        ++diag.blocksSkippedMissingHeader;
      } else if (ExpandBlock(blkObj, combined, effectiveLayer, aciColor, depth)) {
        ++diag.blocksExpanded;
        expanded = true;
      }

      // Emit owned ATTRIB texts using parent transform (dedup across owner map + ins->attribs[])
      auto tryEmitAttrib = [&](const Dwg_Object* sub) {
        if (!sub || sub->fixedtype != DWG_TYPE_ATTRIB) return;
        const uint64_t ah = static_cast<uint64_t>(sub->handle.value);
        if (ah != 0 && !emittedAttribs.insert(ah).second) return;
        ProcessEntity(sub, xform, effectiveLayer, aciColor, depth + 1);
      };
      auto attrIt = entitiesByOwner->find(static_cast<uint64_t>(obj->handle.value));
      if (attrIt != entitiesByOwner->end()) {
        for (const Dwg_Object* sub : attrIt->second) {
          tryEmitAttrib(sub);
        }
      }
      if (ins->has_attribs && ins->attribs && ins->num_owned > 0 && ins->num_owned < 4096) {
        for (BITCODE_BL a = 0; a < ins->num_owned; ++a) {
          const BITCODE_H aRef = ins->attribs[a];
          if (!aRef) continue;
          const Dwg_Object* aObj = aRef->obj ? aRef->obj : dwg_resolve_handle(dwg, aRef->absolute_ref);
          tryEmitAttrib(aObj);
        }
      } else if (ins->has_attribs && ins->first_attrib) {
        const Dwg_Object* firstObj = ins->first_attrib->obj
                                         ? ins->first_attrib->obj
                                         : dwg_resolve_handle(dwg, ins->first_attrib->absolute_ref);
        tryEmitAttrib(firstObj);
      }

      // Keep lightweight Insert anchor only when block couldn't be expanded
      if (!expanded && diag.streamedEntities < kMaxStreamedEntities) {
        const Vec3 worldPos = xform.TransformPoint(insPt.x, insPt.y, insPt.z);
        if (IsReasonablePoint(worldPos.x, worldPos.y)) {
          jstring jLayer = AllocLayerString(effectiveLayer);
          jstring jBlk = SafeNewJString(env, ResolveBlockNameFromObj(blkObj));
          env->CallVoidMethod(sinkObj, methods->onInsert, jLayer, aciColor, jBlk,
                              worldPos.x, worldPos.y, scale.x, scale.y, ins->rotation * kRadToDeg);
          env->DeleteLocalRef(jBlk);
          ReleaseLayerString(jLayer);
          ++diag.streamedEntities;
          CheckJniError("onInsert");
        }
      }
      return;
    }

    // Expand anonymous dimension blocks (*Dxxx) so axis/room dimensions render cleanly
    switch (obj->fixedtype) {
      case DWG_TYPE_DIMENSION_LINEAR:
        if (ent->tio.DIMENSION_LINEAR) {
          EmitDimensionBlock(ent->tio.DIMENSION_LINEAR->block, xform, effectiveLayer, aciColor, depth);
        }
        return;
      case DWG_TYPE_DIMENSION_ALIGNED:
        if (ent->tio.DIMENSION_ALIGNED) {
          EmitDimensionBlock(ent->tio.DIMENSION_ALIGNED->block, xform, effectiveLayer, aciColor, depth);
        }
        return;
      case DWG_TYPE_DIMENSION_ORDINATE:
        if (ent->tio.DIMENSION_ORDINATE) {
          EmitDimensionBlock(ent->tio.DIMENSION_ORDINATE->block, xform, effectiveLayer, aciColor, depth);
        }
        return;
      case DWG_TYPE_DIMENSION_ANG3PT:
        if (ent->tio.DIMENSION_ANG3PT) {
          EmitDimensionBlock(ent->tio.DIMENSION_ANG3PT->block, xform, effectiveLayer, aciColor, depth);
        }
        return;
      case DWG_TYPE_DIMENSION_ANG2LN:
        if (ent->tio.DIMENSION_ANG2LN) {
          EmitDimensionBlock(ent->tio.DIMENSION_ANG2LN->block, xform, effectiveLayer, aciColor, depth);
        }
        return;
      case DWG_TYPE_DIMENSION_RADIUS:
        if (ent->tio.DIMENSION_RADIUS) {
          EmitDimensionBlock(ent->tio.DIMENSION_RADIUS->block, xform, effectiveLayer, aciColor, depth);
        }
        return;
      case DWG_TYPE_DIMENSION_DIAMETER:
        if (ent->tio.DIMENSION_DIAMETER) {
          EmitDimensionBlock(ent->tio.DIMENSION_DIAMETER->block, xform, effectiveLayer, aciColor, depth);
        }
        return;
      default:
        break;
    }

    jstring layerName = AllocLayerString(effectiveLayer);

    switch (obj->fixedtype) {
      case DWG_TYPE_HATCH: {
        ++diag.hatchesSeen;
        const Dwg_Entity_HATCH* hatch = ent->tio.HATCH;
        if (!hatch || (!methods->onHatchSegment && !methods->onHatchBoundary)) {
          ++diag.hatchSkipped;
          break;
        }
        // Preserve exact DWG fields — never invent fake pattern names ("ANSI31") or angles (45 deg)
        const std::string rawPat = (hatch->name && hatch->name[0] != '\0')
                                       ? DecodeUtf8OrCp1254(hatch->name)
                                       : "";
        const std::string patUpper = ToUpperAscii(rawPat);
        const bool isGradient = (hatch->is_gradient_fill != 0);
        const bool isSolidFill = (hatch->is_solid_fill != 0) || isGradient || (patUpper == "SOLID");
        const bool isDouble = (hatch->double_flag != 0);
        const double patAngleDeg = std::isfinite(hatch->angle) ? (hatch->angle * kRadToDeg) : 0.0;
        const double patScale = (std::isfinite(hatch->scale_spacing) && hatch->scale_spacing > 0.0)
                                    ? hatch->scale_spacing
                                    : 0.0;
        const bool hasDefLines = (hatch->deflines != nullptr && hatch->num_deflines > 0);

        if (isGradient) ++diag.hatchGradientSeen;
        if (isSolidFill) {
          ++diag.hatchSolidSeen;
        } else {
          ++diag.hatchPatternSeen;
          if (hasDefLines) ++diag.hatchWithDefLines;
          else ++diag.hatchNoDefLines;
        }
        if (diag.hatchPatternCounts.size() < 64) {
          const std::string patKey = isSolidFill ? "SOLID" : (patUpper.empty() ? "(EMPTY)" : patUpper);
          ++diag.hatchPatternCounts[patKey];
        }

        if (!hatch->paths || hatch->num_paths == 0 || hatch->num_paths > 65536) {
          ++diag.hatchEmptyPaths;
          ++diag.hatchSkippedEmpty;
          ++diag.hatchSkipped;
          break;
        }

        // Compose hatch OCS extrusion matrix with parent INSERT transform
        const Mat4 hatchOcs = Mat4::FromExtrusion(hatch->extrusion.x, hatch->extrusion.y, hatch->extrusion.z);
        const Mat4 hatchXform = Mat4::Multiply(xform, hatchOcs);
        const double elev = std::isfinite(hatch->elevation) ? hatch->elevation : 0.0;

        auto appendUniquePt = [&](std::vector<Vec3>& loop, double x, double y) {
          const Vec3 wp = hatchXform.TransformPoint(x, y, elev);
          if (!IsReasonablePoint(wp.x, wp.y)) return;
          if (!loop.empty()) {
            const Vec3& last = loop.back();
            if (std::abs(wp.x - last.x) < 1e-6 && std::abs(wp.y - last.y) < 1e-6) return;
          }
          loop.push_back(wp);
        };

        auto appendBulgeArc = [&](std::vector<Vec3>& loop, double x1, double y1,
                                  double x2, double y2, double bulge) {
          if (!std::isfinite(bulge) || std::abs(bulge) < 1e-5) {
            appendUniquePt(loop, x1, y1);
            return;
          }
          const double dx = x2 - x1;
          const double dy = y2 - y1;
          const double chord = std::hypot(dx, dy);
          if (chord < 1e-7) {
            appendUniquePt(loop, x1, y1);
            return;
          }
          const double absB = std::abs(bulge);
          const double radius = (chord * (1.0 + absB * absB)) / (4.0 * absB);
          const double halfChord = chord * 0.5;
          const double dist = std::sqrt(std::max(0.0, radius * radius - halfChord * halfChord));
          const double sign = bulge > 0.0 ? 1.0 : -1.0;
          const double nx = (-dy / chord) * sign;
          const double ny = (dx / chord) * sign;
          const double off = absB > 1.0 ? -dist : dist;
          const double cx = (x1 + x2) * 0.5 + nx * off;
          const double cy = (y1 + y2) * 0.5 + ny * off;
          const double startAng = std::atan2(y1 - cy, x1 - cx);
          const double sweep = 4.0 * std::atan(bulge);
          const int steps = 6;
          for (int st = 0; st < steps; ++st) {
            const double ang = startAng + sweep * (static_cast<double>(st) / steps);
            appendUniquePt(loop, cx + std::cos(ang) * radius, cy + std::sin(ang) * radius);
          }
        };

        struct CollectedLoop {
          std::vector<Vec3> pts;
          double minX = 0.0, minY = 0.0, maxX = 0.0, maxY = 0.0;
          BITCODE_BL flag = 0;
          bool closed = true;
          bool hasSpline = false;
        };

        auto appendSampledSpline = [&](std::vector<Vec3>& loop, const std::vector<Vec3>& rawPts) -> bool {
          if (rawPts.size() < 2) return false;
          if (rawPts.size() == 2) {
            appendUniquePt(loop, rawPts[0].x, rawPts[0].y);
            appendUniquePt(loop, rawPts[1].x, rawPts[1].y);
            return true;
          }
          const size_t n = rawPts.size();
          // Bounded smooth Catmull-Rom spline sampling (max 48 pts per segment)
          const size_t maxSamples = 48;
          const size_t segs = n - 1;
          const int subSteps = std::max(1, std::min(6, static_cast<int>(maxSamples / segs)));
          for (size_t k = 0; k < segs; ++k) {
            const Vec3& p0 = (k == 0) ? rawPts[0] : rawPts[k - 1];
            const Vec3& p1 = rawPts[k];
            const Vec3& p2 = rawPts[k + 1];
            const Vec3& p3 = (k + 2 < n) ? rawPts[k + 2] : rawPts[n - 1];
            for (int st = 0; st < subSteps; ++st) {
              const double t = static_cast<double>(st) / static_cast<double>(subSteps);
              const double t2 = t * t;
              const double t3 = t2 * t;
              const double sx = 0.5 * ((2.0 * p1.x) +
                                       (-p0.x + p2.x) * t +
                                       (2.0 * p0.x - 5.0 * p1.x + 4.0 * p2.x - p3.x) * t2 +
                                       (-p0.x + 3.0 * p1.x - 3.0 * p2.x + p3.x) * t3);
              const double sy = 0.5 * ((2.0 * p1.y) +
                                       (-p0.y + p2.y) * t +
                                       (2.0 * p0.y - 5.0 * p1.y + 4.0 * p2.y - p3.y) * t2 +
                                       (-p0.y + 3.0 * p1.y - 3.0 * p2.y + p3.y) * t3);
              appendUniquePt(loop, sx, sy);
            }
          }
          appendUniquePt(loop, rawPts.back().x, rawPts.back().y);
          return true;
        };

        std::vector<CollectedLoop> loops;
        loops.reserve(std::min<size_t>(hatch->num_paths, 16));

        for (BITCODE_BL p = 0; p < hatch->num_paths; ++p) {
          const Dwg_HATCH_Path& path = hatch->paths[p];
          if (path.num_segs_or_paths > kMaxSingleHatchPathSegs) {
            ++diag.hatchSkipped;
            ++diag.hatchSkippedQuota;
            continue;
          }
          std::vector<Vec3> loopPts;
          bool isClosed = true;
          bool pathHasSpline = false;
          const bool isPolylinePath = (path.flag & 2) != 0;
          if (isPolylinePath && path.polyline_paths && path.num_segs_or_paths >= 2) {
            ++diag.hatchPolyPaths;
            isClosed = (path.closed != 0) || (path.num_segs_or_paths >= 3);
            const BITCODE_BL count = path.num_segs_or_paths;
            loopPts.reserve(std::min<size_t>(count * 2, 512));
            for (BITCODE_BL s = 0; s < count; ++s) {
              const auto& a = path.polyline_paths[s];
              const auto& b = path.polyline_paths[(s + 1) % count];
              if (s + 1 < count || path.closed != 0) {
                appendBulgeArc(loopPts, a.point.x, a.point.y, b.point.x, b.point.y, a.bulge);
              } else {
                appendUniquePt(loopPts, a.point.x, a.point.y);
              }
            }
          } else if (path.segs && path.num_segs_or_paths > 0) {
            ++diag.hatchEdgePaths;
            loopPts.reserve(std::min<size_t>(path.num_segs_or_paths * 3, 512));
            for (BITCODE_BL s = 0; s < path.num_segs_or_paths; ++s) {
              const Dwg_HATCH_PathSeg& seg = path.segs[s];
              if (seg.curve_type == 1) {
                ++diag.hatchCurveLine;
                appendUniquePt(loopPts, seg.first_endpoint.x, seg.first_endpoint.y);
                appendUniquePt(loopPts, seg.second_endpoint.x, seg.second_endpoint.y);
              } else if (seg.curve_type == 2 && seg.radius > 0.0 && std::isfinite(seg.radius)) {
                ++diag.hatchCurveArc;
                double startRad = seg.start_angle;
                double endRad = seg.end_angle;
                if (!std::isfinite(startRad) || !std::isfinite(endRad)) continue;
                double sweep = (seg.is_ccw != 0) ? (endRad - startRad) : (startRad - endRad);
                while (sweep <= 0.0) sweep += kTwoPi;
                if (sweep > kTwoPi) sweep = kTwoPi;
                if (seg.is_ccw == 0) sweep = -sweep;
                const int steps = 8;
                const double step = sweep / steps;
                for (int st = 0; st <= steps; ++st) {
                  const double ang = startRad + step * st;
                  appendUniquePt(loopPts, seg.center.x + std::cos(ang) * seg.radius,
                                 seg.center.y + std::sin(ang) * seg.radius);
                }
              } else if (seg.curve_type == 3 && seg.minor_major_ratio > 0.0 &&
                         std::isfinite(seg.minor_major_ratio)) {
                ++diag.hatchCurveEllipse;
                const double mx = seg.endpoint.x;
                const double my = seg.endpoint.y;
                const double nx = -my * seg.minor_major_ratio;
                const double ny = mx * seg.minor_major_ratio;
                double startRad = std::isfinite(seg.start_angle) ? seg.start_angle : 0.0;
                double endRad = std::isfinite(seg.end_angle) ? seg.end_angle : kTwoPi;
                double sweep = (seg.is_ccw != 0) ? (endRad - startRad) : (startRad - endRad);
                while (sweep <= 0.0) sweep += kTwoPi;
                if (sweep > kTwoPi) sweep = kTwoPi;
                if (seg.is_ccw == 0) sweep = -sweep;
                const int steps = 8;
                const double step = sweep / steps;
                for (int st = 0; st <= steps; ++st) {
                  const double t = startRad + step * st;
                  appendUniquePt(loopPts,
                                 seg.center.x + mx * std::cos(t) + nx * std::sin(t),
                                 seg.center.y + my * std::cos(t) + ny * std::sin(t));
                }
              } else if (seg.curve_type == 4) {
                ++diag.hatchCurveSpline;
                std::vector<Vec3> rawSplinePts;
                if (seg.fitpts && seg.num_fitpts >= 2 && seg.num_fitpts < 512) {
                  rawSplinePts.reserve(seg.num_fitpts);
                  for (BITCODE_BL k = 0; k < seg.num_fitpts; ++k) {
                    const double sx = seg.fitpts[k].x;
                    const double sy = seg.fitpts[k].y;
                    if (std::isfinite(sx) && std::isfinite(sy)) rawSplinePts.push_back(Vec3{sx, sy, 0.0});
                  }
                } else if (seg.control_points && seg.num_control_points >= 2 && seg.num_control_points < 512) {
                  rawSplinePts.reserve(seg.num_control_points);
                  for (BITCODE_BL k = 0; k < seg.num_control_points; ++k) {
                    const double sx = seg.control_points[k].point.x;
                    const double sy = seg.control_points[k].point.y;
                    if (std::isfinite(sx) && std::isfinite(sy)) rawSplinePts.push_back(Vec3{sx, sy, 0.0});
                  }
                }
                if (appendSampledSpline(loopPts, rawSplinePts)) {
                  pathHasSpline = true;
                } else {
                  ++diag.hatchSkippedSpline;
                  ++diag.hatchSkipped;
                }
              } else {
                ++diag.hatchCurveUnknown;
              }
            }
          }
          if (loopPts.size() > 3 &&
              std::abs(loopPts.front().x - loopPts.back().x) < 1e-5 &&
              std::abs(loopPts.front().y - loopPts.back().y) < 1e-5) {
            loopPts.pop_back();
          }
          if (loopPts.size() >= 2) {
            CollectedLoop cl;
            cl.minX = cl.maxX = loopPts[0].x;
            cl.minY = cl.maxY = loopPts[0].y;
            for (const Vec3& pt : loopPts) {
              if (pt.x < cl.minX) cl.minX = pt.x;
              if (pt.x > cl.maxX) cl.maxX = pt.x;
              if (pt.y < cl.minY) cl.minY = pt.y;
              if (pt.y > cl.maxY) cl.maxY = pt.y;
            }
            cl.pts = std::move(loopPts);
            cl.flag = path.flag;
            cl.closed = isClosed;
            cl.hasSpline = pathHasSpline;
            loops.push_back(std::move(cl));
          } else {
            ++diag.hatchSkippedEmpty;
            ++diag.hatchSkipped;
          }
        }

        // Emit outer loops as HatchFill; emit inner island/hole loops as boundary segments only
        // so openings/cores inside a multi-path HATCH never get filled over solid.
        bool quotaFull = false;
        const Mat4 identityMat = Mat4::Identity();
        for (size_t i = 0; i < loops.size() && !quotaFull; ++i) {
          const CollectedLoop& cur = loops[i];
          bool isInnerHole = false;
          if (loops.size() > 1 && (cur.flag & 1) == 0) {
            for (size_t j = 0; j < loops.size(); ++j) {
              if (i == j) continue;
              const CollectedLoop& outer = loops[j];
              if (cur.minX > outer.minX + 1e-4 && cur.maxX < outer.maxX - 1e-4 &&
                  cur.minY > outer.minY + 1e-4 && cur.maxY < outer.maxY - 1e-4) {
                isInnerHole = true;
                break;
              }
            }
          }
          if (isInnerHole) ++diag.hatchHoleLoops;

          if (!isInnerHole && cur.closed && cur.pts.size() >= 3 &&
              (methods->onHatchBoundaryEx || methods->onHatchBoundary)) {
            if (!EmitHatchBoundaryLoop(layerName, aciColor, cur.pts, isSolidFill,
                                       rawPat, patAngleDeg, patScale, isDouble, cur.hasSpline)) {
              if (diag.hatchLoopsEmitted >= kMaxHatchFillLoops) quotaFull = true;
            }
          } else if (methods->onHatchSegment) {
            if (cur.hasSpline) ++diag.hatchSplineFallback;
            const size_t n = cur.pts.size();
            const size_t segCount = (cur.closed && n > 2) ? n : (n - 1);
            for (size_t s = 0; s < segCount && !quotaFull; ++s) {
              const Vec3& a = cur.pts[s];
              const Vec3& b = cur.pts[(s + 1) % n];
              if (!EmitHatchSegTransformed(layerName, aciColor, identityMat, a.x, a.y, b.x, b.y)) {
                quotaFull = true;
              }
            }
          }
        }
        break;
      }
      case DWG_TYPE_SOLID: {
        ++diag.solidsSeen;
        const Dwg_Entity_SOLID* solid = ent->tio.SOLID;
        if (!solid) { ++diag.hatchSkipped; break; }
        const Mat4 sXform = Mat4::Multiply(xform, Mat4::FromExtrusion(solid->extrusion.x, solid->extrusion.y, solid->extrusion.z));
        const double z = std::isfinite(solid->elevation) ? solid->elevation : 0.0;
        EmitSolidQuad(layerName, aciColor, sXform,
                      Vec3{solid->corner1.x, solid->corner1.y, z},
                      Vec3{solid->corner2.x, solid->corner2.y, z},
                      Vec3{solid->corner3.x, solid->corner3.y, z},
                      Vec3{solid->corner4.x, solid->corner4.y, z});
        break;
      }
      case DWG_TYPE_TRACE: {
        ++diag.tracesSeen;
        const Dwg_Entity_TRACE* trc = ent->tio.TRACE;
        if (!trc) { ++diag.hatchSkipped; break; }
        const Mat4 tXform = Mat4::Multiply(xform, Mat4::FromExtrusion(trc->extrusion.x, trc->extrusion.y, trc->extrusion.z));
        const double z = std::isfinite(trc->elevation) ? trc->elevation : 0.0;
        EmitSolidQuad(layerName, aciColor, tXform,
                      Vec3{trc->corner1.x, trc->corner1.y, z},
                      Vec3{trc->corner2.x, trc->corner2.y, z},
                      Vec3{trc->corner3.x, trc->corner3.y, z},
                      Vec3{trc->corner4.x, trc->corner4.y, z});
        break;
      }
      case DWG_TYPE__3DFACE: {
        ++diag.faces3dSeen;
        const Dwg_Entity__3DFACE* f = ent->tio._3DFACE;
        if (!f) { ++diag.hatchSkipped; break; }
        EmitSolidQuad(layerName, aciColor, xform,
                      Vec3{f->corner1.x, f->corner1.y, std::isfinite(f->corner1.z) ? f->corner1.z : 0.0},
                      Vec3{f->corner2.x, f->corner2.y, std::isfinite(f->corner2.z) ? f->corner2.z : 0.0},
                      Vec3{f->corner4.x, f->corner4.y, std::isfinite(f->corner4.z) ? f->corner4.z : 0.0},
                      Vec3{f->corner3.x, f->corner3.y, std::isfinite(f->corner3.z) ? f->corner3.z : 0.0});
        break;
      }
      case DWG_TYPE_LINE: {
        const Dwg_Entity_LINE* line = ent->tio.LINE;
        if (line) {
          if (diag.streamedEntities >= kMaxStreamedEntities) {
            ++diag.quotaSkipped;
          } else {
            const Vec3 a = xform.TransformPoint(line->start.x, line->start.y,
                                                std::isfinite(line->start.z) ? line->start.z : 0.0);
            const Vec3 b = xform.TransformPoint(line->end.x, line->end.y,
                                                std::isfinite(line->end.z) ? line->end.z : 0.0);
            if (IsReasonablePoint(a.x, a.y) && IsReasonablePoint(b.x, b.y)) {
              env->CallVoidMethod(sinkObj, methods->onLine, layerName, aciColor, a.x, a.y, b.x, b.y);
              ++diag.streamedEntities;
            }
          }
        }
        break;
      }
      case DWG_TYPE_LWPOLYLINE: {
        const Dwg_Entity_LWPOLYLINE* pl = ent->tio.LWPOLYLINE;
        if (pl && pl->num_points >= 2 && pl->points) {
          std::vector<jdouble> xy;
          xy.reserve(static_cast<size_t>(pl->num_points) * 2);
          for (BITCODE_BL p = 0; p < pl->num_points; ++p) {
            const Vec3 wp = xform.TransformPoint(pl->points[p].x, pl->points[p].y, 0.0);
            if (IsReasonablePoint(wp.x, wp.y)) {
              xy.push_back(wp.x);
              xy.push_back(wp.y);
            }
          }
          std::vector<jdouble> bulges;
          if (pl->bulges && pl->num_bulges > 0) {
            const double det = xform.m[0][0] * xform.m[1][1] - xform.m[0][1] * xform.m[1][0];
            const double sign = det < 0.0 ? -1.0 : 1.0;
            bulges.reserve(static_cast<size_t>(pl->num_bulges));
            for (BITCODE_BL b = 0; b < pl->num_bulges; ++b) {
              bulges.push_back(pl->bulges[b] * sign);
            }
          }
          const jboolean closed = static_cast<jboolean>((pl->flag & 0x200) != 0);
          EmitPolyline(layerName, aciColor, xy, bulges, closed);
        }
        break;
      }
      case DWG_TYPE_POLYLINE_2D: {
        ++diag.polyline2dSeen;
        const Dwg_Entity_POLYLINE_2D* pl = ent->tio.POLYLINE_2D;
        if (pl) {
          std::vector<jdouble> xy;
          std::vector<jdouble> bulges;
          const double det = xform.m[0][0] * xform.m[1][1] - xform.m[0][1] * xform.m[1][0];
          const double sign = det < 0.0 ? -1.0 : 1.0;

          auto pushVertex = [&](const Dwg_Object* vObj) {
            if (!vObj || vObj->fixedtype != DWG_TYPE_VERTEX_2D || !vObj->tio.entity || !vObj->tio.entity->tio.VERTEX_2D) return;
            const auto* v = vObj->tio.entity->tio.VERTEX_2D;
            const Vec3 wp = xform.TransformPoint(v->point.x, v->point.y, 0.0);
            if (IsReasonablePoint(wp.x, wp.y)) {
              xy.push_back(wp.x);
              xy.push_back(wp.y);
              bulges.push_back(v->bulge * sign);
            }
          };

          if (pl->vertex && pl->num_owned > 0 && pl->num_owned < 65536) {
            for (BITCODE_BL k = 0; k < pl->num_owned; ++k) {
              const BITCODE_H vRef = pl->vertex[k];
              if (!vRef) continue;
              const Dwg_Object* vObj = vRef->obj ? vRef->obj : dwg_resolve_handle(dwg, vRef->absolute_ref);
              pushVertex(vObj);
            }
          } else {
            auto vIt = entitiesByOwner->find(static_cast<uint64_t>(obj->handle.value));
            if (vIt != entitiesByOwner->end()) {
              for (const Dwg_Object* vObj : vIt->second) pushVertex(vObj);
            }
          }
          EmitPolyline(layerName, aciColor, xy, bulges, static_cast<jboolean>((pl->flag & 1) != 0));
        }
        break;
      }
      case DWG_TYPE_ARC: {
        const Dwg_Entity_ARC* arc = ent->tio.ARC;
        if (arc && arc->radius > 0.0 && std::isfinite(arc->radius)) {
          double uScale = 1.0;
          if (xform.IsUniform2DScale(uScale)) {
            const Vec3 wc = xform.TransformPoint(arc->center.x, arc->center.y, 0.0);
            const Vec3 dirStart = xform.TransformDir(std::cos(arc->start_angle), std::sin(arc->start_angle), 0.0);
            const Vec3 dirEnd = xform.TransformDir(std::cos(arc->end_angle), std::sin(arc->end_angle), 0.0);
            if (IsReasonablePoint(wc.x, wc.y) && diag.streamedEntities < kMaxStreamedEntities) {
              env->CallVoidMethod(sinkObj, methods->onArc, layerName, aciColor,
                                  wc.x, wc.y, arc->radius * uScale,
                                  std::atan2(dirStart.y, dirStart.x) * kRadToDeg,
                                  std::atan2(dirEnd.y, dirEnd.x) * kRadToDeg);
              ++diag.streamedEntities;
            }
          } else {
            // Non-uniform or mirrored block scale -> tessellate arc through full Mat4
            double sweep = arc->end_angle - arc->start_angle;
            while (sweep <= 0.0) sweep += kTwoPi;
            if (sweep > kTwoPi) sweep = kTwoPi;
            const int segs = 12;
            std::vector<jdouble> xy;
            xy.reserve((segs + 1) * 2);
            for (int s = 0; s <= segs; ++s) {
              const double a = arc->start_angle + sweep * (static_cast<double>(s) / segs);
              const Vec3 wp = xform.TransformPoint(
                  arc->center.x + std::cos(a) * arc->radius,
                  arc->center.y + std::sin(a) * arc->radius, 0.0);
              if (IsReasonablePoint(wp.x, wp.y)) {
                xy.push_back(wp.x);
                xy.push_back(wp.y);
              }
            }
            EmitPolyline(layerName, aciColor, xy, {}, JNI_FALSE);
          }
        }
        break;
      }
      case DWG_TYPE_CIRCLE: {
        const Dwg_Entity_CIRCLE* c = ent->tio.CIRCLE;
        if (c && c->radius > 0.0 && std::isfinite(c->radius)) {
          double uScale = 1.0;
          if (xform.IsUniform2DScale(uScale)) {
            const Vec3 wc = xform.TransformPoint(c->center.x, c->center.y, 0.0);
            if (IsReasonablePoint(wc.x, wc.y) && diag.streamedEntities < kMaxStreamedEntities) {
              env->CallVoidMethod(sinkObj, methods->onCircle, layerName, aciColor,
                                  wc.x, wc.y, c->radius * uScale);
              ++diag.streamedEntities;
            }
          } else {
            const int segs = 16;
            std::vector<jdouble> xy;
            xy.reserve(segs * 2);
            for (int s = 0; s < segs; ++s) {
              const double a = kTwoPi * (static_cast<double>(s) / segs);
              const Vec3 wp = xform.TransformPoint(
                  c->center.x + std::cos(a) * c->radius,
                  c->center.y + std::sin(a) * c->radius, 0.0);
              if (IsReasonablePoint(wp.x, wp.y)) {
                xy.push_back(wp.x);
                xy.push_back(wp.y);
              }
            }
            EmitPolyline(layerName, aciColor, xy, {}, JNI_TRUE);
          }
        }
        break;
      }
      case DWG_TYPE_ELLIPSE: {
        ++diag.ellipsesSeen;
        const Dwg_Entity_ELLIPSE* el = ent->tio.ELLIPSE;
        if (el && el->axis_ratio > 0.0 && std::isfinite(el->axis_ratio)) {
          const double mx = el->sm_axis.x;
          const double my = el->sm_axis.y;
          const double ratio = el->axis_ratio;
          const double nx = -my * ratio;
          const double ny = mx * ratio;
          double start = el->start_angle;
          double end = el->end_angle;
          if (!std::isfinite(start)) start = 0.0;
          if (!std::isfinite(end)) end = kTwoPi;
          double sweep = end - start;
          while (sweep <= 0.0) sweep += kTwoPi;
          if (sweep > kTwoPi) sweep = kTwoPi;
          const bool closed = sweep >= (kTwoPi - 1e-3);
          const int segs = closed ? 24 : 16;
          std::vector<jdouble> xy;
          xy.reserve((segs + 1) * 2);
          for (int s = 0; s <= (closed ? segs - 1 : segs); ++s) {
            const double t = start + sweep * (static_cast<double>(s) / segs);
            const double lx = el->center.x + mx * std::cos(t) + nx * std::sin(t);
            const double ly = el->center.y + my * std::cos(t) + ny * std::sin(t);
            const Vec3 wp = xform.TransformPoint(lx, ly, 0.0);
            if (IsReasonablePoint(wp.x, wp.y)) {
              xy.push_back(wp.x);
              xy.push_back(wp.y);
            }
          }
          EmitPolyline(layerName, aciColor, xy, {}, static_cast<jboolean>(closed));
        }
        break;
      }
      case DWG_TYPE_LEADER: {
        ++diag.leadersSeen;
        const Dwg_Entity_LEADER* ldr = ent->tio.LEADER;
        if (ldr && ldr->points && ldr->num_points >= 2 && ldr->num_points < 2048) {
          std::vector<jdouble> xy;
          xy.reserve(static_cast<size_t>(ldr->num_points) * 2);
          for (BITCODE_BL k = 0; k < ldr->num_points; ++k) {
            const Vec3 wp = xform.TransformPoint(
                ldr->points[k].x, ldr->points[k].y,
                std::isfinite(ldr->points[k].z) ? ldr->points[k].z : 0.0);
            if (IsReasonablePoint(wp.x, wp.y)) {
              xy.push_back(wp.x);
              xy.push_back(wp.y);
            }
          }
          EmitPolyline(layerName, aciColor, xy, {}, JNI_FALSE);
        }
        break;
      }
      case DWG_TYPE_TEXT: {
        const Dwg_Entity_TEXT* txt = ent->tio.TEXT;
        if (txt && txt->text_value && txt->text_value[0] != '\0') {
          const Mat4 tXform = Mat4::Multiply(xform, Mat4::FromExtrusion(txt->extrusion.x, txt->extrusion.y, txt->extrusion.z));
          const bool useAlign = (txt->horiz_alignment != 0 || txt->vert_alignment != 0) &&
                                IsReasonablePoint(txt->alignment_pt.x, txt->alignment_pt.y) &&
                                (std::abs(txt->alignment_pt.x) > 1e-6 || std::abs(txt->alignment_pt.y) > 1e-6);
          const double ax = useAlign ? txt->alignment_pt.x : txt->ins_pt.x;
          const double ay = useAlign ? txt->alignment_pt.y : txt->ins_pt.y;
          const Vec3 wp = tXform.TransformPoint(ax, ay, 0.0);
          const Vec3 dir = tXform.TransformDir(std::cos(txt->rotation), std::sin(txt->rotation), 0.0);
          const double rotDeg = std::atan2(dir.y, dir.x) * kRadToDeg;
          const double h = txt->height * tXform.ScaleYMagnitude();
          EmitTextStyledInternal(layerName, aciColor, wp, h, rotDeg, txt->text_value, JNI_FALSE,
                                 txt->width_factor, static_cast<jint>(txt->horiz_alignment),
                                 static_cast<jint>(txt->vert_alignment), 7, 0.0);
        }
        break;
      }
      case DWG_TYPE_ATTRIB: {
        ++diag.attribsSeen;
        const Dwg_Entity_ATTRIB* att = ent->tio.ATTRIB;
        if (att && att->text_value && att->text_value[0] != '\0') {
          const Mat4 aXform = Mat4::Multiply(xform, Mat4::FromExtrusion(att->extrusion.x, att->extrusion.y, att->extrusion.z));
          const bool useAlign = (att->horiz_alignment != 0 || att->vert_alignment != 0) &&
                                IsReasonablePoint(att->alignment_pt.x, att->alignment_pt.y) &&
                                (std::abs(att->alignment_pt.x) > 1e-6 || std::abs(att->alignment_pt.y) > 1e-6);
          const double ax = useAlign ? att->alignment_pt.x : att->ins_pt.x;
          const double ay = useAlign ? att->alignment_pt.y : att->ins_pt.y;
          const Vec3 wp = aXform.TransformPoint(ax, ay, 0.0);
          const Vec3 dir = aXform.TransformDir(std::cos(att->rotation), std::sin(att->rotation), 0.0);
          const double rotDeg = std::atan2(dir.y, dir.x) * kRadToDeg;
          const double h = att->height * aXform.ScaleYMagnitude();
          EmitTextStyledInternal(layerName, aciColor, wp, h, rotDeg, att->text_value, JNI_FALSE,
                                 att->width_factor, static_cast<jint>(att->horiz_alignment),
                                 static_cast<jint>(att->vert_alignment), 7, 0.0);
        }
        break;
      }
      case DWG_TYPE_MTEXT: {
        const Dwg_Entity_MTEXT* mtxt = ent->tio.MTEXT;
        if (mtxt && mtxt->text && mtxt->text[0] != '\0') {
          // MTEXT ins_pt and x_axis_dir are already in enclosing WCS/block space
          const Vec3 wp = xform.TransformPoint(
              mtxt->ins_pt.x, mtxt->ins_pt.y,
              std::isfinite(mtxt->ins_pt.z) ? mtxt->ins_pt.z : 0.0);
          double dx = mtxt->x_axis_dir.x;
          double dy = mtxt->x_axis_dir.y;
          if (!std::isfinite(dx) || !std::isfinite(dy) || (std::abs(dx) < 1e-9 && std::abs(dy) < 1e-9)) {
            dx = 1.0;
            dy = 0.0;
          }
          const Vec3 dir = xform.TransformDir(dx, dy, 0.0);
          const double rotDeg = std::atan2(dir.y, dir.x) * kRadToDeg;
          const double h = mtxt->text_height * xform.ScaleYMagnitude();
          if (depth > 0) ++diag.mtextInBlocksEmitted;
          EmitTextStyledInternal(layerName, aciColor, wp, h, rotDeg, mtxt->text, JNI_TRUE,
                                 1.0, 0, 0, static_cast<jint>(mtxt->attachment), mtxt->rect_width);
        }
        break;
      }
      default: {
        ++diag.unsupportedSkipped;
        if (diag.otherTypeCounts.size() < 64) {
          ++diag.otherTypeCounts[GetObjectTypeLabel(obj)];
        }
        break;
      }
    }

    ReleaseLayerString(layerName);
    CheckJniError("ProcessEntity");
  }
};
#endif

ErrorCode ParseWithLibreDwg(JNIEnv* env, const char* filePath, int64_t maxBytes, jobject sinkObj) {
  const int64_t effectiveMaxBytes = maxBytes > 0 ? maxBytes : kDefaultMaxFileSizeBytes;
  char magic[7] = {};
  int64_t fileSize = 0;
  ErrorCode headerIo = ReadFileHeader(filePath, magic, fileSize);
  if (headerIo != ErrorCode::Ok) return headerIo;
  if (fileSize > effectiveMaxBytes) return ErrorCode::FileTooLarge;
  ErrorCode versionStatus = ValidateMagicHeader(magic, 6);
  if (versionStatus != ErrorCode::Ok) return versionStatus;
  const bool isExperimental = IsExperimentalVersion(magic);

#if defined(HAVE_LIBREDWG) && HAVE_LIBREDWG
  SinkMethods methods;
  if (!methods.Resolve(env, sinkObj)) return ErrorCode::ParseFailed;

  Dwg_Data dwg{};
  int rc = dwg_read_file(filePath, &dwg);
  const bool hadReadWarnings = (rc != 0);
  if (rc >= DWG_ERR_CRITICAL && dwg.num_objects == 0) {
    LOGE("dwg_read_file failed rc=0x%x objects=0 for %s", rc, magic);
    dwg_free(&dwg);
    return ErrorCode::ParseFailed;
  }

  // --- Header info: INSUNITS, EXTMIN, EXTMAX ---
  const int insUnits = static_cast<int>(dwg.header_vars.INSUNITS);
  const double extMinX = dwg.header_vars.EXTMIN.x;
  const double extMinY = dwg.header_vars.EXTMIN.y;
  const double extMaxX = dwg.header_vars.EXTMAX.x;
  const double extMaxY = dwg.header_vars.EXTMAX.y;
  const bool hasValidExtents =
      IsReasonablePoint(extMinX, extMinY) && IsReasonablePoint(extMaxX, extMaxY) &&
      extMaxX > extMinX && extMaxY > extMinY;
  if (methods.onHeaderInfo) {
    env->CallVoidMethod(sinkObj, methods.onHeaderInfo,
                        static_cast<jint>(insUnits),
                        extMinX, extMinY, extMaxX, extMaxY,
                        static_cast<jboolean>(hasValidExtents));
    if (env->ExceptionCheck()) env->ExceptionClear();
  }

  jstring defaultLayerName = env->NewStringUTF("0");
  bool hitMemoryOrJniError = false;

  // --- Pass 1: Full LAYER table extraction & handle indexing ---
  std::unordered_map<uint64_t, std::string> layerByHandle;
  std::unordered_set<std::string> emittedLayers;
  layerByHandle.reserve(128);
  emittedLayers.reserve(128);

  auto emitLayerStruct = [&](const Dwg_Object_LAYER* layer, uint64_t handleVal) {
    if (!layer || !layer->name || layer->name[0] == '\0' || hitMemoryOrJniError) return;
    std::string decodedName = DecodeUtf8OrCp1254(layer->name);
    if (decodedName.empty()) return;
    if (handleVal != 0) layerByHandle[handleVal] = decodedName;
    if (emittedLayers.insert(decodedName).second) {
      jstring jname = SafeNewJString(env, decodedName);
      env->CallVoidMethod(sinkObj, methods.onLayer, jname,
                          static_cast<jint>(layer->color.index),
                          static_cast<jboolean>(layer->off == 0),
                          static_cast<jboolean>(layer->frozen != 0));
      env->DeleteLocalRef(jname);
      if (env->ExceptionCheck()) {
        env->ExceptionClear();
        hitMemoryOrJniError = true;
      }
    }
  };

  for (BITCODE_BL i = 0; i < dwg.num_objects && !hitMemoryOrJniError; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if ((obj.fixedtype == DWG_TYPE_LAYER || obj.type == DWG_TYPE_LAYER) &&
        obj.tio.object && obj.tio.object->tio.LAYER) {
      emitLayerStruct(obj.tio.object->tio.LAYER, static_cast<uint64_t>(obj.handle.value));
    }
  }
  for (BITCODE_BL i = 0; i < dwg.num_objects && !hitMemoryOrJniError; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if ((obj.fixedtype == DWG_TYPE_LAYER_CONTROL || obj.type == DWG_TYPE_LAYER_CONTROL) &&
        obj.tio.object && obj.tio.object->tio.LAYER_CONTROL) {
      const Dwg_Object_LAYER_CONTROL* lc = obj.tio.object->tio.LAYER_CONTROL;
      if (lc->entries && lc->num_entries > 0 && lc->num_entries < 65536) {
        for (BITCODE_BL j = 0; j < lc->num_entries && !hitMemoryOrJniError; ++j) {
          const BITCODE_H ref = lc->entries[j];
          if (!ref) continue;
          const Dwg_Object* layerObj = ref->obj ? ref->obj : dwg_resolve_handle(&dwg, ref->absolute_ref);
          if (layerObj && layerObj->tio.object && layerObj->tio.object->tio.LAYER &&
              (layerObj->fixedtype == DWG_TYPE_LAYER || layerObj->type == DWG_TYPE_LAYER)) {
            emitLayerStruct(layerObj->tio.object->tio.LAYER, static_cast<uint64_t>(layerObj->handle.value));
          }
        }
      }
    }
  }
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

  // --- Pass 2: Index BLOCK_HEADERs and owner->entities map ---
  std::unordered_map<uint64_t, const Dwg_Object*> blockByHandle;
  std::unordered_map<uint64_t, std::vector<const Dwg_Object*>> entitiesByOwner;
  uint64_t modelSpaceHandle = 0;
  if (dwg.header_vars.BLOCK_RECORD_MSPACE) {
    modelSpaceHandle = static_cast<uint64_t>(dwg.header_vars.BLOCK_RECORD_MSPACE->absolute_ref);
    if (modelSpaceHandle == 0 && dwg.header_vars.BLOCK_RECORD_MSPACE->obj) {
      modelSpaceHandle = static_cast<uint64_t>(dwg.header_vars.BLOCK_RECORD_MSPACE->obj->handle.value);
    }
  }

  ParseContext ctx;
  ctx.env = env;
  ctx.sinkObj = sinkObj;
  ctx.methods = &methods;
  ctx.dwg = &dwg;
  ctx.defaultLayerName = defaultLayerName;
  ctx.layerByHandle = &layerByHandle;
  ctx.blockByHandle = &blockByHandle;
  ctx.entitiesByOwner = &entitiesByOwner;
  ctx.hitMemoryOrJniError = hitMemoryOrJniError;
  if (hasValidExtents) {
    ctx.maxHatchSegLen = std::max(extMaxX - extMinX, extMaxY - extMinY) * 4.0;
  }

  for (BITCODE_BL i = 0; i < dwg.num_objects; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if ((obj.fixedtype == DWG_TYPE_BLOCK_HEADER || obj.type == DWG_TYPE_BLOCK_HEADER) &&
        obj.tio.object && obj.tio.object->tio.BLOCK_HEADER) {
      const uint64_t h = static_cast<uint64_t>(obj.handle.value);
      blockByHandle[h] = &obj;
      ++ctx.diag.blockHeaders;
      const char* bname = obj.tio.object->tio.BLOCK_HEADER->name;
      if (ctx.diag.blockNameSamples.size() < 12 && bname && bname[0] != '\0') {
        ctx.diag.blockNameSamples.push_back(DecodeUtf8OrCp1254(bname));
      }
      if (modelSpaceHandle == 0 && bname && ::strcasecmp(bname, "*Model_Space") == 0) {
        modelSpaceHandle = h;
      }
    } else if (obj.supertype == DWG_SUPERTYPE_ENTITY && obj.tio.entity) {
      const uint64_t ownerH = obj.tio.entity->ownerhandle
                                  ? static_cast<uint64_t>(obj.tio.entity->ownerhandle->absolute_ref)
                                  : 0;
      entitiesByOwner[ownerH].push_back(&obj);
    }
  }

  for (const auto& kv : blockByHandle) {
    auto eIt = entitiesByOwner.find(kv.first);
    const bool hasByOwner = (eIt != entitiesByOwner.end() && !eIt->second.empty());
    const bool hasByLinked = !hasByOwner && (get_first_owned_entity(kv.second) != nullptr);
    if (hasByOwner || hasByLinked) {
      ++ctx.diag.blocksWithEntities;
    } else {
      ++ctx.diag.blocksEmpty;
    }
  }

  // --- Pass 3: Traverse ONLY *Model_Space entities and expand INSERT/DIMENSION blocks ---
  std::unordered_set<uint64_t> emittedRoots;
  const Mat4 identity = Mat4::Identity();

  if (modelSpaceHandle != 0) {
    auto msIt = entitiesByOwner.find(modelSpaceHandle);
    if (msIt != entitiesByOwner.end()) {
      for (const Dwg_Object* entObj : msIt->second) {
        if (ctx.hitMemoryOrJniError) break;
        emittedRoots.insert(static_cast<uint64_t>(entObj->handle.value));
        ctx.ProcessEntity(entObj, identity, "0", 7, 0);
      }
    }
  }

  // Also include entities tagged entmode == 2 (implicit Model Space) not yet emitted
  for (BITCODE_BL i = 0; i < dwg.num_objects && !ctx.hitMemoryOrJniError; ++i) {
    const Dwg_Object& obj = dwg.object[i];
    if (obj.supertype != DWG_SUPERTYPE_ENTITY || !obj.tio.entity) continue;
    if (obj.tio.entity->entmode != 2) continue;
    const uint64_t h = static_cast<uint64_t>(obj.handle.value);
    if (emittedRoots.insert(h).second) {
      ctx.ProcessEntity(&obj, identity, "0", 7, 0);
    }
  }

  // Last-resort fallback if Model Space ownership is completely absent in a damaged AC1018 file
  if (ctx.diag.streamedEntities == 0 && ctx.diag.hatchSegmentsEmitted == 0 && !ctx.hitMemoryOrJniError) {
    LOGW("Model space empty; falling back to top-level entity scan for %s", magic);
    for (BITCODE_BL i = 0; i < dwg.num_objects && !ctx.hitMemoryOrJniError; ++i) {
      const Dwg_Object& obj = dwg.object[i];
      if (obj.supertype != DWG_SUPERTYPE_ENTITY || !obj.tio.entity) continue;
      const uint64_t ownerH = obj.tio.entity->ownerhandle
                                  ? static_cast<uint64_t>(obj.tio.entity->ownerhandle->absolute_ref)
                                  : 0;
      if (ownerH != 0 && blockByHandle.find(ownerH) != blockByHandle.end() && ownerH != modelSpaceHandle) {
        continue;
      }
      ctx.ProcessEntity(&obj, identity, "0", 7, 0);
    }
  }

  const std::string diagSummary = ctx.diag.FormatSummary();
  const std::string topOthLog = DiagnosticCounters::FormatTopCounts(ctx.diag.otherTypeCounts, 10);
  const std::string topPatLog = DiagnosticCounters::FormatTopCounts(ctx.diag.hatchPatternCounts, 8);
  std::string blkNames;
  for (size_t i = 0; i < ctx.diag.blockNameSamples.size(); ++i) {
    if (i > 0) blkNames += ',';
    blkNames += ctx.diag.blockNameSamples[i];
  }
  LOGW("DWG %s parsed: objects=%u layers=%zu streamed=%d ext=[%.2f,%.2f..%.2f,%.2f] validExt=%d units=%d diag={%s}",
       magic, dwg.num_objects, emittedLayers.size(), ctx.diag.streamedEntities,
       extMinX, extMinY, extMaxX, extMaxY, hasValidExtents ? 1 : 0, insUnits, diagSummary.c_str());
  LOGW("DWG %s subtypes: othTop={%s} hatchPat={%s} hatchMeta(def=%d,noDef=%d,holes=%d,splOk=%d,splAtla=%d,bos=%d,snr=%d,kota=%d) hatchPaths(poly=%d,edge=%d,empty=%d) curves(line=%d,arc=%d,ell=%d,spl=%d,unk=%d) blocks(hdr=%d,nonEmpty=%d,empty=%d,anon=%d,skipHdr=%d,skipEmp=%d,skipDepth=%d,skipCycle=%d,names=[%s])",
       magic, topOthLog.c_str(), topPatLog.c_str(),
       ctx.diag.hatchWithDefLines, ctx.diag.hatchNoDefLines, ctx.diag.hatchHoleLoops,
       ctx.diag.hatchSplineFallback, ctx.diag.hatchSkippedSpline, ctx.diag.hatchSkippedEmpty,
       ctx.diag.hatchSkippedBounds, ctx.diag.hatchSkippedQuota,
       ctx.diag.hatchPolyPaths, ctx.diag.hatchEdgePaths, ctx.diag.hatchEmptyPaths,
       ctx.diag.hatchCurveLine, ctx.diag.hatchCurveArc, ctx.diag.hatchCurveEllipse,
       ctx.diag.hatchCurveSpline, ctx.diag.hatchCurveUnknown,
       ctx.diag.blockHeaders, ctx.diag.blocksWithEntities, ctx.diag.blocksEmpty,
       ctx.diag.anonBlocksExpanded, ctx.diag.blocksSkippedMissingHeader,
       ctx.diag.blocksSkippedEmpty, ctx.diag.blocksSkippedMaxDepth, ctx.diag.blocksSkippedCycle,
       blkNames.c_str());

  if (!ctx.hitMemoryOrJniError) {
    if (methods.onDiagnosticSummary) {
      jstring jDiag = SafeNewJString(env, diagSummary);
      env->CallVoidMethod(sinkObj, methods.onDiagnosticSummary, jDiag,
                          static_cast<jint>(ctx.diag.blocksExpanded));
      env->DeleteLocalRef(jDiag);
      if (env->ExceptionCheck()) env->ExceptionClear();
    }

    if (methods.onSkipBreakdown) {
      env->CallVoidMethod(sinkObj, methods.onSkipBreakdown,
                          static_cast<jint>(ctx.diag.blocksSkippedMissingHeader),
                          static_cast<jint>(ctx.diag.blocksSkippedEmpty),
                          static_cast<jint>(ctx.diag.blocksSkippedMaxDepth),
                          static_cast<jint>(ctx.diag.blocksSkippedCycle),
                          static_cast<jint>(ctx.diag.anonBlocksExpanded),
                          static_cast<jint>(ctx.diag.hatchSplineFallback),
                          static_cast<jint>(ctx.diag.hatchSkippedSpline),
                          static_cast<jint>(ctx.diag.hatchSkippedBounds),
                          static_cast<jint>(ctx.diag.hatchSkippedQuota));
      if (env->ExceptionCheck()) env->ExceptionClear();
    }

    const jboolean partialFlag = static_cast<jboolean>(isExperimental || hadReadWarnings);
    if (methods.onExtendedSummary) {
      env->CallVoidMethod(sinkObj, methods.onExtendedSummary,
                          static_cast<jint>(ctx.diag.unsupportedSkipped),
                          static_cast<jint>(ctx.diag.proxySkipped),
                          static_cast<jint>(ctx.diag.hatchSegmentsEmitted),
                          static_cast<jint>(ctx.diag.solidEntitiesEmitted),
                          static_cast<jint>(ctx.diag.hatchSkipped),
                          partialFlag);
    } else if (methods.onSummary) {
      env->CallVoidMethod(sinkObj, methods.onSummary,
                          static_cast<jint>(ctx.diag.unsupportedSkipped),
                          static_cast<jint>(ctx.diag.proxySkipped),
                          partialFlag);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
  }

  if (defaultLayerName) env->DeleteLocalRef(defaultLayerName);
  dwg_free(&dwg);
  return ctx.hitMemoryOrJniError ? ErrorCode::OutOfMemory : ErrorCode::Ok;
#else
  (void)env;
  (void)sinkObj;
  (void)isExperimental;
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
  if (!filePath || !sink) return static_cast<jint>(mpcad::dwg::ErrorCode::IoError);
  const char* pathStr = env->GetStringUTFChars(filePath, nullptr);
  if (!pathStr) return static_cast<jint>(mpcad::dwg::ErrorCode::OutOfMemory);
  mpcad::dwg::ErrorCode code = mpcad::dwg::ParseWithLibreDwg(
      env, pathStr, static_cast<int64_t>(maxBytes), sink);
  env->ReleaseStringUTFChars(filePath, pathStr);
  return static_cast<jint>(code);
}

}  // extern "C"
