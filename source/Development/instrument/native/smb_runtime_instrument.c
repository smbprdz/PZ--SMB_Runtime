/*
 * SMB Runtime instrumentation bridge for Windows (SMB_Runtime-instrument.dll).
 * Copyright (c) SIMBAproduz. Public source of the SMB Runtime.
 *
 * ProjectZomboid64.exe creates the JVM straight from jvm.dll. It does not
 * load jli.dll and does not put the JVM bin directory on the DLL search
 * path, so the JVM cannot load instrument.dll for -javaagent. Loaded with
 * -agentpath, this library loads instrument.dll from the running JVM's own
 * bin directory, resolving its dependencies there, and forwards Agent_OnLoad
 * with SMB_Runtime-instrument.jar, which must sit next to this DLL.
 *
 * It imports only KERNEL32, opens no network connection, writes no file and
 * starts no process. When jvm.dll, instrument.dll or the JAR is missing it
 * forwards nothing and the game starts without the bridge. The outcome goes
 * to the SMB_RUNTIME_INSTRUMENT_BRIDGE environment variable, which the SMB
 * Runtime report reads.
 */
#define WIN32_LEAN_AND_MEAN
#include <windows.h>

typedef long (*smb_agent_onload)(void *vm, char *options, void *reserved);

#define SMB_PATH_CHARS 1024
#define SMB_JAR_MIN_BYTES 512
#define SMB_JAR_MAX_BYTES (1024 * 1024)

static WCHAR smb_bin[SMB_PATH_CHARS];
static WCHAR smb_instrument[SMB_PATH_CHARS];
static WCHAR smb_jar[SMB_PATH_CHARS];
static WCHAR smb_short[SMB_PATH_CHARS];
static char smb_options[SMB_PATH_CHARS * 3];

static void smb_status(const WCHAR *value)
{
    SetEnvironmentVariableW(L"SMB_RUNTIME_INSTRUMENT_BRIDGE", value);
}

static int smb_length(const WCHAR *text)
{
    int count = 0;
    while (text[count] != 0) {
        count++;
    }
    return count;
}

static int smb_copy(WCHAR *target, const WCHAR *source)
{
    int index = 0;
    while (source[index] != 0) {
        if (index + 1 >= SMB_PATH_CHARS) {
            return 0;
        }
        target[index] = source[index];
        index++;
    }
    target[index] = 0;
    return 1;
}

static int smb_append(WCHAR *path, const WCHAR *tail)
{
    int at = smb_length(path);
    int index = 0;
    while (tail[index] != 0) {
        if (at + 1 >= SMB_PATH_CHARS) {
            return 0;
        }
        path[at++] = tail[index++];
    }
    path[at] = 0;
    return 1;
}

/* Drops the last `levels` components of an absolute path. */
static int smb_parent(WCHAR *path, int levels)
{
    int end = smb_length(path);
    while (levels-- > 0) {
        while (end > 0 && path[end - 1] != L'\\' && path[end - 1] != L'/') {
            end--;
        }
        if (end <= 1) {
            return 0;
        }
        end--;
        path[end] = 0;
    }
    return 1;
}

static int smb_module_path(HMODULE module, WCHAR *target)
{
    DWORD written = GetModuleFileNameW(module, target, SMB_PATH_CHARS);
    return written > 0 && written < SMB_PATH_CHARS - 1;
}

/* A missing, empty or non-ZIP JAR would make instrument.dll fail later. */
static int smb_plausible_jar(const WCHAR *path)
{
    WIN32_FILE_ATTRIBUTE_DATA data;
    unsigned char magic[4];
    DWORD read = 0;
    HANDLE file;
    int ok;
    if (!GetFileAttributesExW(path, GetFileExInfoStandard, &data)
            || (data.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0
            || data.nFileSizeHigh != 0
            || data.nFileSizeLow < SMB_JAR_MIN_BYTES
            || data.nFileSizeLow > SMB_JAR_MAX_BYTES) {
        return 0;
    }
    file = CreateFileW(path, GENERIC_READ, FILE_SHARE_READ, NULL,
            OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (file == INVALID_HANDLE_VALUE) {
        return 0;
    }
    ok = ReadFile(file, magic, 4, &read, NULL) && read == 4
            && magic[0] == 'P' && magic[1] == 'K'
            && magic[2] == 3 && magic[3] == 4;
    CloseHandle(file);
    return ok;
}

static int smb_is_file(const WCHAR *path)
{
    DWORD attributes = GetFileAttributesW(path);
    return attributes != INVALID_FILE_ATTRIBUTES
            && (attributes & FILE_ATTRIBUTE_DIRECTORY) == 0;
}

/* instrument.dll reads the JAR path in the ANSI code page. */
static int smb_ansi(const WCHAR *path)
{
    BOOL lossy = FALSE;
    int written = WideCharToMultiByte(CP_ACP, WC_NO_BEST_FIT_CHARS, path, -1,
            smb_options, (int) sizeof smb_options, NULL, &lossy);
    return written > 0 && !lossy;
}

__declspec(dllexport) long Agent_OnLoad(void *vm, char *options,
        void *reserved)
{
    HMODULE jvm;
    HMODULE self;
    HMODULE instrument;
    FARPROC entry;
    smb_agent_onload forward;
    long result;
    (void) options;

    jvm = GetModuleHandleW(L"jvm.dll");
    if (jvm == NULL || !smb_module_path(jvm, smb_bin)
            || !smb_parent(smb_bin, 2)
            || !smb_copy(smb_instrument, smb_bin)
            || !smb_append(smb_instrument, L"\\instrument.dll")) {
        smb_status(L"skipped:jvm_not_found");
        return 0;
    }
    if (!smb_is_file(smb_instrument)) {
        smb_status(L"skipped:instrument_missing");
        return 0;
    }
    if (!GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS
                    | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT,
                (LPCWSTR) (const void *) smb_options, &self)
            || !smb_module_path(self, smb_jar)
            || !smb_parent(smb_jar, 1)
            || !smb_append(smb_jar, L"\\SMB_Runtime-instrument.jar")) {
        smb_status(L"skipped:bridge_path_unknown");
        return 0;
    }
    if (!smb_plausible_jar(smb_jar)) {
        smb_status(L"skipped:jar_missing");
        return 0;
    }
    if (!smb_ansi(smb_jar)) {
        DWORD written = GetShortPathNameW(smb_jar, smb_short, SMB_PATH_CHARS);
        if (written == 0 || written >= SMB_PATH_CHARS || !smb_ansi(smb_short)) {
            smb_status(L"skipped:jar_path_not_ansi");
            return 0;
        }
    }
    instrument = LoadLibraryExW(smb_instrument, NULL,
            LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR | LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
    if (instrument == NULL) {
        instrument = LoadLibraryExW(smb_instrument, NULL,
                LOAD_WITH_ALTERED_SEARCH_PATH);
    }
    if (instrument == NULL) {
        smb_status(L"skipped:instrument_load_failed");
        return 0;
    }
    entry = GetProcAddress(instrument, "Agent_OnLoad");
    if (entry == NULL) {
        smb_status(L"skipped:instrument_entry_missing");
        return 0;
    }
    forward = (smb_agent_onload) (void *) entry;
    result = forward(vm, smb_options, reserved);
    smb_status(result == 0 ? L"forwarded" : L"instrument_onload_failed");
    return result;
}

BOOL WINAPI DllMainCRTStartup(HINSTANCE instance, DWORD reason, LPVOID reserved)
{
    (void) instance;
    (void) reason;
    (void) reserved;
    return TRUE;
}
