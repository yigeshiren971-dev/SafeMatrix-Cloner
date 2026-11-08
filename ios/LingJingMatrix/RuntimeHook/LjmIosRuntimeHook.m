#import <Foundation/Foundation.h>
#import <objc/runtime.h>

static NSString *sOrigBundleId = nil;
static NSString *sCloneBundleId = nil;
static NSUUID *sVirtualVendorUUID = nil;

static NSString *(*sOrigBundleIdentifierIMP)(id, SEL) = NULL;
static id (*sOrigObjectForInfoKeyIMP)(id, SEL, NSString *) = NULL;
static NSDictionary *(*sOrigInfoDictionaryIMP)(id, SEL) = NULL;
static NSUUID *(*sOrigIdentifierForVendorIMP)(id, SEL) = NULL;

static NSString *ljm_hooked_bundleIdentifier(id self, SEL _cmd) {
    NSString *orig = sOrigBundleIdentifierIMP ? sOrigBundleIdentifierIMP(self, _cmd) : nil;
    if (self == [NSBundle mainBundle] && sOrigBundleId != nil && sOrigBundleId.length > 0) {
        return sOrigBundleId;
    }
    if (orig != nil && sCloneBundleId != nil && [orig isEqualToString:sCloneBundleId] && sOrigBundleId != nil) {
        return sOrigBundleId;
    }
    return orig;
}

static id ljm_hooked_objectForInfoDictionaryKey(id self, SEL _cmd, NSString *key) {
    if (self == [NSBundle mainBundle] && key != nil && [key isEqualToString:@"CFBundleIdentifier"]) {
        if (sOrigBundleId != nil && sOrigBundleId.length > 0) {
            return sOrigBundleId;
        }
    }
    return sOrigObjectForInfoKeyIMP ? sOrigObjectForInfoKeyIMP(self, _cmd, key) : nil;
}

static NSDictionary *ljm_hooked_infoDictionary(id self, SEL _cmd) {
    NSDictionary *origDict = sOrigInfoDictionaryIMP ? sOrigInfoDictionaryIMP(self, _cmd) : nil;
    if (self == [NSBundle mainBundle] && origDict != nil && sOrigBundleId != nil && sOrigBundleId.length > 0) {
        NSMutableDictionary *patched = [origDict mutableCopy];
        patched[@"CFBundleIdentifier"] = sOrigBundleId;
        return [patched copy];
    }
    return origDict;
}

static NSUUID *ljm_hooked_identifierForVendor(id self, SEL _cmd) {
    if (sVirtualVendorUUID != nil) {
        return sVirtualVendorUUID;
    }
    return sOrigIdentifierForVendorIMP ? sOrigIdentifierForVendorIMP(self, _cmd) : nil;
}

__attribute__((constructor))
static void ljm_ios_runtime_hook_init(void) {
    @autoreleasepool {
        NSBundle *mainBundle = [NSBundle mainBundle];
        NSString *profilePath = [mainBundle.bundlePath stringByAppendingPathComponent:@"ljm_clone_profile.json"];
        NSData *data = [NSData dataWithContentsOfFile:profilePath];
        if (data != nil) {
            NSDictionary *json = [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];
            if ([json isKindOfClass:[NSDictionary class]]) {
                NSString *srcId = json[@"sourceBundleId"];
                NSString *clnId = json[@"clonedBundleId"];
                NSString *vendorStr = json[@"virtualVendorId"];
                if ([srcId isKindOfClass:[NSString class]] && srcId.length > 0) {
                    sOrigBundleId = [srcId copy];
                }
                if ([clnId isKindOfClass:[NSString class]] && clnId.length > 0) {
                    sCloneBundleId = [clnId copy];
                }
                if ([vendorStr isKindOfClass:[NSString class]] && vendorStr.length > 0) {
                    sVirtualVendorUUID = [[NSUUID alloc] initWithUUIDString:vendorStr];
                }
            }
        }

        if (sOrigBundleId == nil || sOrigBundleId.length == 0) {
            return;
        }

        Class bundleCls = [NSBundle class];
        Method mBundleId = class_getInstanceMethod(bundleCls, @selector(bundleIdentifier));
        if (mBundleId != NULL) {
            sOrigBundleIdentifierIMP = (NSString *(*)(id, SEL))method_getImplementation(mBundleId);
            method_setImplementation(mBundleId, (IMP)ljm_hooked_bundleIdentifier);
        }

        Method mObjKey = class_getInstanceMethod(bundleCls, @selector(objectForInfoDictionaryKey:));
        if (mObjKey != NULL) {
            sOrigObjectForInfoKeyIMP = (id (*)(id, SEL, NSString *))method_getImplementation(mObjKey);
            method_setImplementation(mObjKey, (IMP)ljm_hooked_objectForInfoDictionaryKey);
        }

        Method mInfoDict = class_getInstanceMethod(bundleCls, @selector(infoDictionary));
        if (mInfoDict != NULL) {
            sOrigInfoDictionaryIMP = (NSDictionary *(*)(id, SEL))method_getImplementation(mInfoDict);
            method_setImplementation(mInfoDict, (IMP)ljm_hooked_infoDictionary);
        }

        Class uiDeviceCls = NSClassFromString(@"UIDevice");
        if (uiDeviceCls != Nil && sVirtualVendorUUID != nil) {
            Method mVendor = class_getInstanceMethod(uiDeviceCls, NSSelectorFromString(@"identifierForVendor"));
            if (mVendor != NULL) {
                sOrigIdentifierForVendorIMP = (NSUUID *(*)(id, SEL))method_getImplementation(mVendor);
                method_setImplementation(mVendor, (IMP)ljm_hooked_identifierForVendor);
            }
        }
    }
}
