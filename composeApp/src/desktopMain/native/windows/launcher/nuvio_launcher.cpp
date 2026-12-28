#define UNICODE
#define _UNICODE
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX

#include <windows.h>
#include <shellapi.h>
#include <jni.h>

#include <algorithm>
#include <string>
#include <vector>

namespace {

using CreateJavaVmFn = jint(JNICALL*)(JavaVM**, void**, void*);

void showError(const std::wstring& message) {
    MessageBoxW(nullptr, message.c_str(), L"Nuvio", MB_OK | MB_ICONERROR);
}

std::wstring getExecutablePath() {
    std::wstring buffer(MAX_PATH, L'\0');
    for (;;) {
        DWORD copied = GetModuleFileNameW(nullptr, buffer.data(), static_cast<DWORD>(buffer.size()));
        if (copied == 0) return {};
        if (copied < buffer.size()) {
            buffer.resize(copied);
            return buffer;
        }
        buffer.resize(buffer.size() * 2);
    }
}

std::wstring parentDirectory(const std::wstring& path) {
    const auto sep = path.find_last_of(L"\\/");
    return sep == std::wstring::npos ? L"." : path.substr(0, sep);
}

std::wstring utf8ToWide(const std::string& input) {
    if (input.empty()) return {};
    const int needed = MultiByteToWideChar(CP_UTF8, 0, input.data(), static_cast<int>(input.size()), nullptr, 0);
    if (needed <= 0) return {};
    std::wstring out(static_cast<size_t>(needed), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, input.data(), static_cast<int>(input.size()), out.data(), needed);
    return out;
}

std::string wideToAcp(const std::wstring& input) {
    if (input.empty()) return {};
    const int needed = WideCharToMultiByte(CP_ACP, 0, input.data(), static_cast<int>(input.size()), nullptr, 0, nullptr, nullptr);
    if (needed <= 0) return {};
    std::string out(static_cast<size_t>(needed), '\0');
    WideCharToMultiByte(CP_ACP, 0, input.data(), static_cast<int>(input.size()), out.data(), needed, nullptr, nullptr);
    return out;
}

void replaceAll(std::wstring& text, const std::wstring& needle, const std::wstring& replacement) {
    if (needle.empty()) return;
    size_t pos = 0;
    while ((pos = text.find(needle, pos)) != std::wstring::npos) {
        text.replace(pos, needle.size(), replacement);
        pos += replacement.size();
    }
}

std::wstring trim(std::wstring s) {
    while (!s.empty() && (s.back() == L'\r' || s.back() == L'\n' || s.back() == L' ' || s.back() == L'\t')) {
        s.pop_back();
    }
    size_t start = 0;
    while (start < s.size() && (s[start] == L' ' || s[start] == L'\t')) {
        ++start;
    }
    if (start > 0) s.erase(0, start);
    return s;
}

struct LauncherConfig {
    std::wstring mainClass;
    std::vector<std::wstring> classpathEntries;
    std::vector<std::wstring> jvmOptions;
};

bool parseCfgFile(
    const std::wstring& cfgPath,
    const std::wstring& rootDir,
    const std::wstring& appDir,
    LauncherConfig& outConfig
) {
    HANDLE h = CreateFileW(
        cfgPath.c_str(),
        GENERIC_READ,
        FILE_SHARE_READ | FILE_SHARE_WRITE,
        nullptr,
        OPEN_EXISTING,
        FILE_ATTRIBUTE_NORMAL,
        nullptr
    );
    if (h == INVALID_HANDLE_VALUE) return false;
    LARGE_INTEGER fileSize{};
    if (!GetFileSizeEx(h, &fileSize) || fileSize.QuadPart <= 0 || fileSize.QuadPart > 16 * 1024 * 1024) {
        CloseHandle(h);
        return false;
    }
    std::string raw(static_cast<size_t>(fileSize.QuadPart), '\0');
    DWORD bytesRead = 0;
    const BOOL ok = ReadFile(h, raw.data(), static_cast<DWORD>(raw.size()), &bytesRead, nullptr);
    CloseHandle(h);
    if (!ok) return false;
    raw.resize(bytesRead);
    if (raw.size() >= 3 && static_cast<unsigned char>(raw[0]) == 0xEF &&
        static_cast<unsigned char>(raw[1]) == 0xBB && static_cast<unsigned char>(raw[2]) == 0xBF) {
        raw.erase(0, 3);
    }

    std::wstring section;
    size_t lineStart = 0;
    while (lineStart <= raw.size()) {
        size_t lineEnd = raw.find('\n', lineStart);
        if (lineEnd == std::string::npos) lineEnd = raw.size();
        std::wstring line = trim(utf8ToWide(raw.substr(lineStart, lineEnd - lineStart)));
        lineStart = lineEnd + 1;

        if (line.empty() || line[0] == L'#' || line[0] == L';') continue;
        if (line.front() == L'[' && line.back() == L']') {
            section = line.substr(1, line.size() - 2);
            continue;
        }
        const auto eq = line.find(L'=');
        if (eq == std::wstring::npos) continue;
        std::wstring key = trim(line.substr(0, eq));
        std::wstring value = trim(line.substr(eq + 1));
        replaceAll(value, L"$APPDIR", appDir);
        replaceAll(value, L"$ROOTDIR", rootDir);

        if (section == L"Application") {
            if (key == L"app.mainclass") {
                outConfig.mainClass = value;
            } else if (key == L"app.classpath") {
                outConfig.classpathEntries.push_back(value);
            }
        } else if (section == L"JavaOptions") {
            if (key == L"java-options") {
                outConfig.jvmOptions.push_back(value);
            }
        }
    }
    return !outConfig.mainClass.empty();
}

void prependPathEnv(const std::wstring& dirA, const std::wstring& dirB) {
    DWORD len = GetEnvironmentVariableW(L"PATH", nullptr, 0);
    std::wstring current;
    if (len > 1) {
        current.resize(len - 1);
        GetEnvironmentVariableW(L"PATH", current.data(), len);
    }
    std::wstring updated = dirA + L";" + dirB;
    if (!current.empty()) {
        updated += L";" + current;
    }
    SetEnvironmentVariableW(L"PATH", updated.c_str());
}

void preloadRuntimeDll(const std::wstring& runtimeBin, const wchar_t* dllName) {
    const std::wstring full = runtimeBin + L"\\" + dllName;
    if (GetFileAttributesW(full.c_str()) != INVALID_FILE_ATTRIBUTES) {
        LoadLibraryExW(full.c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    }
}

}  // namespace

int WINAPI wWinMain(HINSTANCE, HINSTANCE, PWSTR, int) {
    const std::wstring exePath = getExecutablePath();
    if (exePath.empty()) {
        showError(L"Failed to resolve Nuvio executable path.");
        return 1;
    }

    const std::wstring rootDir = parentDirectory(exePath);
    const std::wstring appDir = rootDir + L"\\app";
    const std::wstring cfgPath = appDir + L"\\Nuvio.cfg";
    const std::wstring runtimeBin = rootDir + L"\\runtime\\bin";
    const std::wstring runtimeServerBin = runtimeBin + L"\\server";
    const std::wstring jvmDllPath = runtimeServerBin + L"\\jvm.dll";

    LauncherConfig cfg;
    if (!parseCfgFile(cfgPath, rootDir, appDir, cfg)) {
        showError(L"Failed to read launcher configuration:\n" + cfgPath);
        return 1;
    }

    prependPathEnv(runtimeBin, runtimeServerBin);
    SetDllDirectoryW(runtimeBin.c_str());
    preloadRuntimeDll(runtimeBin, L"vcruntime140.dll");
    preloadRuntimeDll(runtimeBin, L"vcruntime140_1.dll");
    preloadRuntimeDll(runtimeBin, L"msvcp140.dll");
    preloadRuntimeDll(runtimeBin, L"jli.dll");

    HMODULE jvmModule = LoadLibraryExW(jvmDllPath.c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    SetDllDirectoryW(nullptr);
    if (!jvmModule) {
        showError(L"Failed to load Java runtime:\n" + jvmDllPath);
        return 1;
    }

    auto createJavaVm = reinterpret_cast<CreateJavaVmFn>(GetProcAddress(jvmModule, "JNI_CreateJavaVM"));
    if (!createJavaVm) {
        showError(L"Java runtime is missing JNI_CreateJavaVM.");
        return 1;
    }

    std::vector<std::string> encodedOptions;
    encodedOptions.reserve(cfg.jvmOptions.size() + 3);

    if (!cfg.classpathEntries.empty()) {
        std::wstring cp = L"-Djava.class.path=";
        for (size_t i = 0; i < cfg.classpathEntries.size(); ++i) {
            if (i > 0) cp += L';';
            cp += cfg.classpathEntries[i];
        }
        encodedOptions.push_back(wideToAcp(cp));
    }

    encodedOptions.push_back(wideToAcp(L"-Djpackage.app-path=" + exePath));
    for (const auto& opt : cfg.jvmOptions) {
        encodedOptions.push_back(wideToAcp(opt));
    }

    std::vector<JavaVMOption> vmOptions(encodedOptions.size());
    for (size_t i = 0; i < encodedOptions.size(); ++i) {
        vmOptions[i].optionString = encodedOptions[i].data();
        vmOptions[i].extraInfo = nullptr;
    }

    JavaVMInitArgs vmArgs{};
    vmArgs.version = JNI_VERSION_10;
    vmArgs.nOptions = static_cast<jint>(vmOptions.size());
    vmArgs.options = vmOptions.data();
    vmArgs.ignoreUnrecognized = JNI_TRUE;

    JavaVM* vm = nullptr;
    JNIEnv* env = nullptr;
    const jint vmResult = createJavaVm(&vm, reinterpret_cast<void**>(&env), &vmArgs);
    if (vmResult != JNI_OK || !vm || !env) {
        showError(L"Failed to initialize the Nuvio Java runtime (code " + std::to_wstring(vmResult) + L").");
        return 1;
    }

    std::wstring mainClassInternal = cfg.mainClass;
    std::replace(mainClassInternal.begin(), mainClassInternal.end(), L'.', L'/');
    const std::string mainClassUtf8 = wideToAcp(mainClassInternal);

    jclass mainClass = env->FindClass(mainClassUtf8.c_str());
    if (!mainClass) {
        env->ExceptionDescribe();
        vm->DestroyJavaVM();
        showError(L"Could not locate main class: " + cfg.mainClass);
        return 1;
    }

    jmethodID mainMethod = env->GetStaticMethodID(mainClass, "main", "([Ljava/lang/String;)V");
    if (!mainMethod) {
        env->ExceptionDescribe();
        vm->DestroyJavaVM();
        showError(L"Could not locate main(String[]) entry point.");
        return 1;
    }

    jclass stringClass = env->FindClass("java/lang/String");
    int argc = 0;
    LPWSTR* argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    const jsize appArgCount = (argv && argc > 1) ? static_cast<jsize>(argc - 1) : 0;
    jobjectArray jArgs = env->NewObjectArray(appArgCount, stringClass, nullptr);
    for (jsize i = 0; i < appArgCount; ++i) {
        const std::wstring arg = argv[i + 1];
        jstring jArg = env->NewString(reinterpret_cast<const jchar*>(arg.data()), static_cast<jsize>(arg.size()));
        env->SetObjectArrayElement(jArgs, i, jArg);
        env->DeleteLocalRef(jArg);
    }
    if (argv) LocalFree(argv);

    env->CallStaticVoidMethod(mainClass, mainMethod, jArgs);
    const bool hadException = env->ExceptionCheck() == JNI_TRUE;
    if (hadException) {
        env->ExceptionDescribe();
    }

    vm->DestroyJavaVM();
    return hadException ? 1 : 0;
}
