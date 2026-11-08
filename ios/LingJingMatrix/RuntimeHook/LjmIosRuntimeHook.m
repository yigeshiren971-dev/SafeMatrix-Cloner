#import <Foundation/Foundation.h>
#import <objc/runtime.h>

static NSString *sOrigBundleId = nil;
static NSString *sCloneBundleId = nil;
static NSUUID *sVirtualVendorUUID = nil;

static NSUUID *(*sOrigIdentifierForVendorIMP)(id, SEL) = NULL;
static NSString *(*sOrigBundleIdentifierIMP)(id, SEL) = NULL;
static id (*sOrigObjectForInfoKeyIMP)(id, SEL, NSString *) = NULL;
static NSDictionary *(*sOrigInfoDictionaryIMP)(id, SEL) = NULL;

static NSUUID *ljm_hooked_identifierForVendor(id self, SEL _cmd) {
    if (sVirtualVendorUUID != nil) {
        return sVirtualVendorUUID;
    }
    return sOrigIdentifierForVendorIMP ? sOrigIdentifierForVendorIMP(self, _cmd) : nil;
}

static NSString *ljm_hooked_bundleIdentifier(id self, SEL _cmd) {
    if (self == [NSBundle mainBundle] && sOrigBundleId != nil && sOrigBundleId.length > 0) {
        return sOrigBundleId;
    }
    return sOrigBundleIdentifierIMP ? sOrigBundleIdentifierIMP(self, _cmd) : nil;
}

static id ljm_hooked_objectForInfoDictionaryKey(id self, SEL _cmd, NSString *key) {
    if (self == [NSBundle mainBundle] && sOrigBundleId != nil && [key isEqualToString:@"CFBundleIdentifier"]) {
        return sOrigBundleId;
    }
    return sOrigObjectForInfoKeyIMP ? sOrigObjectForInfoKeyIMP(self, _cmd, key) : nil;
}

static NSDictionary *ljm_hooked_infoDictionary(id self, SEL _cmd) {
    NSDictionary *orig = sOrigInfoDictionaryIMP ? sOrigInfoDictionaryIMP(self, _cmd) : nil;
    if (self == [NSBundle mainBundle] && sOrigBundleId != nil && [orig isKindOfClass:[NSDictionary class]]) {
        NSMutableDictionary *copy = [orig mutableCopy];
        copy[@"CFBundleIdentifier"] = sOrigBundleId;
        return [copy copy];
    }
    return orig;
}

static void ljm_heal_ios_sandbox_directories(void) {
    NSFileManager *fm = [NSFileManager defaultManager];
    NSString *home = NSHomeDirectory();
    if (home.length == 0) return;

    NSArray<NSString *> *requiredDirs = @[
        [home stringByAppendingPathComponent:@"Documents"],
        [home stringByAppendingPathComponent:@"Library"],
        [home stringByAppendingPathComponent:@"Library/Caches"],
        [home stringByAppendingPathComponent:@"Library/Preferences"],
        [home stringByAppendingPathComponent:@"Library/Application Support"],
        [home stringByAppendingPathComponent:@"tmp"]
    ];
    for (NSString *dir in requiredDirs) {
        if (![fm fileExistsAtPath:dir]) {
            [fm createDirectoryAtPath:dir withIntermediateDirectories:YES attributes:nil error:nil];
        }
    }

    NSString *marker = [home stringByAppendingPathComponent:@"Documents/.ljm_v106_healed"];
    if (![fm fileExistsAtPath:marker]) {
        NSString *cachesDir = [home stringByAppendingPathComponent:@"Library/Caches"];
        NSArray<NSString *> *items = [fm contentsOfDirectoryAtPath:cachesDir error:nil];
        for (NSString *item in items) {
            NSString *lower = [item lowercaseString];
            if ([lower containsString:@"safemode"] || [lower containsString:@"crash"] || [lower containsString:@"avmp"] || [lower containsString:@"sg_"]) {
                [fm removeItemAtPath:[cachesDir stringByAppendingPathComponent:item] error:nil];
            }
        }
        [@"106" writeToFile:marker atomically:YES encoding:NSUTF8StringEncoding error:nil];
    }
}

__attribute__((constructor))
static void ljm_ios_runtime_hook_init(void) {
    @autoreleasepool {
        ljm_heal_ios_sandbox_directories();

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

        Class nsBundleCls = [NSBundle class];
        if (nsBundleCls != Nil && sOrigBundleId != nil) {
            Method mBid = class_getInstanceMethod(nsBundleCls, @selector(bundleIdentifier));
            if (mBid != NULL) {
                sOrigBundleIdentifierIMP = (NSString *(*)(id, SEL))method_getImplementation(mBid);
                method_setImplementation(mBid, (IMP)ljm_hooked_bundleIdentifier);
            }
            Method mObjKey = class_getInstanceMethod(nsBundleCls, @selector(objectForInfoDictionaryKey:));
            if (mObjKey != NULL) {
                sOrigObjectForInfoKeyIMP = (id (*)(id, SEL, NSString *))method_getImplementation(mObjKey);
                method_setImplementation(mObjKey, (IMP)ljm_hooked_objectForInfoDictionaryKey);
            }
            Method mInfoDict = class_getInstanceMethod(nsBundleCls, @selector(infoDictionary));
            if (mInfoDict != NULL) {
                sOrigInfoDictionaryIMP = (NSDictionary *(*)(id, SEL))method_getImplementation(mInfoDict);
                method_setImplementation(mInfoDict, (IMP)ljm_hooked_infoDictionary);
            }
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
