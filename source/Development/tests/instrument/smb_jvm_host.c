/*
 * Test host for the SMB Runtime instrumentation bridge. Not shipped.
 *
 * Creates the JVM straight from jvm.dll, the way ProjectZomboid64.exe does:
 * no java.exe, no jli.dll, and the JVM bin directory is not on the DLL
 * search path. Then it runs a main class through the system class loader.
 *
 * usage: smb-jvm-host <jvm.dll> <jvm option>... -- <main class> [arguments]
 * exit:  0 main returned, 2 usage, 3 JVM creation failed, 4 main threw
 */
#include <jni.h>
#include <windows.h>
#include <stdio.h>
#include <string.h>

typedef jint (JNICALL *smb_create_vm)(JavaVM **, void **, void *);

#define SMB_MAX_OPTIONS 64

int main(int argc, char **argv)
{
    JavaVMOption options[SMB_MAX_OPTIONS];
    JavaVMInitArgs init;
    JavaVM *vm = NULL;
    JNIEnv *env = NULL;
    HMODULE library;
    smb_create_vm create;
    jclass mainClass;
    jmethodID mainMethod;
    jclass stringClass;
    jobjectArray mainArguments;
    char className[512];
    int count = 0;
    int index;
    int separator = -1;
    jint result;

    if (argc < 4) {
        fprintf(stderr, "SMB_JVM_HOST usage\n");
        return 2;
    }
    for (index = 2; index < argc; index++) {
        if (strcmp(argv[index], "--") == 0) {
            separator = index;
            break;
        }
        if (count >= SMB_MAX_OPTIONS) {
            fprintf(stderr, "SMB_JVM_HOST too_many_options\n");
            return 2;
        }
        options[count].optionString = argv[index];
        options[count].extraInfo = NULL;
        count++;
    }
    if (separator < 0 || separator + 1 >= argc
            || strlen(argv[separator + 1]) >= sizeof className) {
        fprintf(stderr, "SMB_JVM_HOST usage\n");
        return 2;
    }

    library = LoadLibraryA(argv[1]);
    if (library == NULL) {
        fprintf(stderr, "SMB_JVM_HOST jvm_load_failed error=%lu\n",
                (unsigned long) GetLastError());
        return 3;
    }
    create = (smb_create_vm) (void *) GetProcAddress(library,
            "JNI_CreateJavaVM");
    if (create == NULL) {
        fprintf(stderr, "SMB_JVM_HOST create_symbol_missing\n");
        return 3;
    }
    init.version = JNI_VERSION_10;
    init.nOptions = count;
    init.options = options;
    init.ignoreUnrecognized = JNI_FALSE;
    result = create(&vm, (void **) &env, &init);
    if (result != JNI_OK) {
        fprintf(stderr, "SMB_JVM_HOST create_failed result=%ld\n",
                (long) result);
        return 3;
    }

    strcpy(className, argv[separator + 1]);
    for (index = 0; className[index] != 0; index++) {
        if (className[index] == '.') {
            className[index] = '/';
        }
    }
    mainClass = (*env)->FindClass(env, className);
    if (mainClass == NULL) {
        (*env)->ExceptionDescribe(env);
        fprintf(stderr, "SMB_JVM_HOST main_class_missing\n");
        (*vm)->DestroyJavaVM(vm);
        return 4;
    }
    mainMethod = (*env)->GetStaticMethodID(env, mainClass, "main",
            "([Ljava/lang/String;)V");
    stringClass = (*env)->FindClass(env, "java/lang/String");
    if (mainMethod == NULL || stringClass == NULL) {
        (*env)->ExceptionDescribe(env);
        (*vm)->DestroyJavaVM(vm);
        return 4;
    }
    mainArguments = (*env)->NewObjectArray(env,
            argc - separator - 2, stringClass, NULL);
    for (index = separator + 2; index < argc; index++) {
        jstring value = (*env)->NewStringUTF(env, argv[index]);
        (*env)->SetObjectArrayElement(env, mainArguments,
                index - separator - 2, value);
    }
    (*env)->CallStaticVoidMethod(env, mainClass, mainMethod, mainArguments);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*vm)->DestroyJavaVM(vm);
        return 4;
    }
    (*vm)->DestroyJavaVM(vm);
    return 0;
}
