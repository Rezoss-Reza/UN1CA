.class public final Lio/mesalabs/unica/settings/extra/MockLocationApps;
.super Ljava/lang/Object;
.source "MockLocationApps.java"


# static fields
.field static final KEY_APP:Ljava/lang/String; = "unica_mock_location_app"

.field static final KEY_ENABLED:Ljava/lang/String; = "unica_mock_location"

.field private static final OP:Ljava/lang/String; = "android:mock_location"

.field private static final PERMISSION:Ljava/lang/String; = "android.permission.ACCESS_MOCK_LOCATION"

.field private static final TAG:Ljava/lang/String; = "UnicaMockLocation"


# direct methods
.method private constructor <init>()V
    .registers 1

    .line 34
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    return-void
.end method

.method static declared-synchronized apply(Landroid/content/Context;)V
    .registers 10

    const-class v0, Lio/mesalabs/unica/settings/extra/MockLocationApps;

    monitor-enter v0

    .line 113
    :try_start_3
    const-class v1, Landroid/app/AppOpsManager;

    invoke-virtual {p0, v1}, Landroid/content/Context;->getSystemService(Ljava/lang/Class;)Ljava/lang/Object;

    move-result-object v1

    check-cast v1, Landroid/app/AppOpsManager;
    :try_end_b
    .catchall {:try_start_3 .. :try_end_b} :catchall_78

    .line 114
    if-nez v1, :cond_f

    monitor-exit v0

    return-void

    .line 115
    :cond_f
    :try_start_f
    invoke-static {p0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->isEnabled(Landroid/content/Context;)Z

    move-result v2

    .line 116
    invoke-static {p0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->selected(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v3

    .line 117
    invoke-virtual {v3}, Ljava/lang/String;->isEmpty()Z

    move-result v4
    :try_end_1b
    .catchall {:try_start_f .. :try_end_1b} :catchall_78

    if-eqz v4, :cond_1f

    monitor-exit v0

    return-void

    .line 119
    :cond_1f
    :try_start_1f
    invoke-static {p0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->candidates(Landroid/content/Context;)Ljava/util/List;

    move-result-object p0

    invoke-interface {p0}, Ljava/util/List;->iterator()Ljava/util/Iterator;

    move-result-object p0

    :goto_27
    invoke-interface {p0}, Ljava/util/Iterator;->hasNext()Z

    move-result v4

    if-eqz v4, :cond_76

    invoke-interface {p0}, Ljava/util/Iterator;->next()Ljava/lang/Object;

    move-result-object v4

    check-cast v4, Landroid/content/pm/PackageInfo;

    .line 120
    iget-object v5, v4, Landroid/content/pm/PackageInfo;->packageName:Ljava/lang/String;

    .line 121
    iget-object v4, v4, Landroid/content/pm/PackageInfo;->applicationInfo:Landroid/content/pm/ApplicationInfo;

    iget v4, v4, Landroid/content/pm/ApplicationInfo;->uid:I
    :try_end_39
    .catchall {:try_start_1f .. :try_end_39} :catchall_78

    .line 124
    :try_start_39
    const-string v6, "android:mock_location"

    invoke-virtual {v1, v6, v4, v5}, Landroid/app/AppOpsManager;->unsafeCheckOpNoThrow(Ljava/lang/String;ILjava/lang/String;)I

    move-result v6
    :try_end_3f
    .catch Ljava/lang/RuntimeException; {:try_start_39 .. :try_end_3f} :catch_5c
    .catchall {:try_start_39 .. :try_end_3f} :catchall_78

    .line 128
    nop

    .line 129
    :try_start_40
    invoke-virtual {v5, v3}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v7

    .line 130
    if-eqz v2, :cond_4f

    if-eqz v7, :cond_4f

    .line 131
    if-eqz v6, :cond_5b

    .line 132
    const/4 v6, 0x0

    invoke-static {v1, v4, v5, v6}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->setMode(Landroid/app/AppOpsManager;ILjava/lang/String;I)V

    goto :goto_5b

    .line 134
    :cond_4f
    if-nez v7, :cond_55

    if-eqz v2, :cond_5b

    if-nez v6, :cond_5b

    .line 135
    :cond_55
    const/4 v7, 0x2

    if-eq v6, v7, :cond_5b

    .line 136
    invoke-static {v1, v4, v5, v7}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->setMode(Landroid/app/AppOpsManager;ILjava/lang/String;I)V

    .line 139
    :cond_5b
    :goto_5b
    goto :goto_27

    .line 125
    :catch_5c
    move-exception v4

    .line 126
    const-string v6, "UnicaMockLocation"

    new-instance v7, Ljava/lang/StringBuilder;

    invoke-direct {v7}, Ljava/lang/StringBuilder;-><init>()V

    const-string v8, "check failed for "

    invoke-virtual {v7, v8}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v7

    invoke-virtual {v7, v5}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v5

    invoke-virtual {v5}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v5

    invoke-static {v6, v5, v4}, Landroid/util/Log;->w(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)I
    :try_end_75
    .catchall {:try_start_40 .. :try_end_75} :catchall_78

    .line 127
    goto :goto_27

    .line 140
    :cond_76
    monitor-exit v0

    return-void

    .line 112
    :catchall_78
    move-exception p0

    :try_start_79
    monitor-exit v0
    :try_end_7a
    .catchall {:try_start_79 .. :try_end_7a} :catchall_78

    throw p0
.end method

.method static applyAsync(Landroid/content/Context;)V
    .registers 2

    .line 75
    const-string v0, ""

    invoke-static {p0, v0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->applyAsync(Landroid/content/Context;Ljava/lang/String;)V

    .line 76
    return-void
.end method

.method static applyAsync(Landroid/content/Context;Ljava/lang/String;)V
    .registers 4

    .line 84
    invoke-virtual {p0}, Landroid/content/Context;->getApplicationContext()Landroid/content/Context;

    move-result-object v0

    if-eqz v0, :cond_b

    .line 85
    invoke-virtual {p0}, Landroid/content/Context;->getApplicationContext()Landroid/content/Context;

    move-result-object p0

    goto :goto_c

    :cond_b
    nop

    .line 86
    :goto_c
    new-instance v0, Ljava/lang/Thread;

    new-instance v1, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;

    invoke-direct {v1, p1, p0}, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;-><init>(Ljava/lang/String;Landroid/content/Context;)V

    const-string p0, "UnicaMockLocation"

    invoke-direct {v0, v1, p0}, Ljava/lang/Thread;-><init>(Ljava/lang/Runnable;Ljava/lang/String;)V

    .line 94
    invoke-virtual {v0}, Ljava/lang/Thread;->start()V

    .line 95
    return-void
.end method

.method static candidates(Landroid/content/Context;)Ljava/util/List;
    .registers 8
    .annotation system Ldalvik/annotation/Signature;
        value = {
            "(",
            "Landroid/content/Context;",
            ")",
            "Ljava/util/List<",
            "Landroid/content/pm/PackageInfo;",
            ">;"
        }
    .end annotation

    .line 52
    new-instance v0, Ljava/util/ArrayList;

    invoke-direct {v0}, Ljava/util/ArrayList;-><init>()V

    .line 53
    invoke-virtual {p0}, Landroid/content/Context;->getPackageManager()Landroid/content/pm/PackageManager;

    move-result-object p0

    .line 56
    const/16 v1, 0x1000

    :try_start_b
    invoke-virtual {p0, v1}, Landroid/content/pm/PackageManager;->getInstalledPackages(I)Ljava/util/List;

    move-result-object p0
    :try_end_f
    .catch Ljava/lang/RuntimeException; {:try_start_b .. :try_end_f} :catch_42

    .line 60
    nop

    .line 61
    invoke-interface {p0}, Ljava/util/List;->iterator()Ljava/util/Iterator;

    move-result-object p0

    :cond_14
    :goto_14
    invoke-interface {p0}, Ljava/util/Iterator;->hasNext()Z

    move-result v1

    if-eqz v1, :cond_41

    invoke-interface {p0}, Ljava/util/Iterator;->next()Ljava/lang/Object;

    move-result-object v1

    check-cast v1, Landroid/content/pm/PackageInfo;

    .line 62
    iget-object v2, v1, Landroid/content/pm/PackageInfo;->requestedPermissions:[Ljava/lang/String;

    if-eqz v2, :cond_14

    iget-object v2, v1, Landroid/content/pm/PackageInfo;->applicationInfo:Landroid/content/pm/ApplicationInfo;

    if-nez v2, :cond_29

    goto :goto_14

    .line 63
    :cond_29
    iget-object v2, v1, Landroid/content/pm/PackageInfo;->requestedPermissions:[Ljava/lang/String;

    array-length v3, v2

    const/4 v4, 0x0

    :goto_2d
    if-ge v4, v3, :cond_40

    aget-object v5, v2, v4

    .line 64
    const-string v6, "android.permission.ACCESS_MOCK_LOCATION"

    invoke-virtual {v6, v5}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v5

    if-eqz v5, :cond_3d

    .line 65
    invoke-interface {v0, v1}, Ljava/util/List;->add(Ljava/lang/Object;)Z

    .line 66
    goto :goto_40

    .line 63
    :cond_3d
    add-int/lit8 v4, v4, 0x1

    goto :goto_2d

    .line 69
    :cond_40
    :goto_40
    goto :goto_14

    .line 70
    :cond_41
    return-object v0

    .line 57
    :catch_42
    move-exception p0

    .line 58
    const-string v1, "UnicaMockLocation"

    const-string v2, "package list failed"

    invoke-static {v1, v2, p0}, Landroid/util/Log;->w(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)I

    .line 59
    return-object v0
.end method

.method static isEnabled(Landroid/content/Context;)Z
    .registers 3

    .line 37
    invoke-virtual {p0}, Landroid/content/Context;->getContentResolver()Landroid/content/ContentResolver;

    move-result-object p0

    const-string v0, "unica_mock_location"

    const/4 v1, 0x0

    invoke-static {p0, v0, v1}, Landroid/provider/Settings$System;->getInt(Landroid/content/ContentResolver;Ljava/lang/String;I)I

    move-result p0

    if-eqz p0, :cond_e

    const/4 v1, 0x1

    :cond_e
    return v1
.end method

.method static declared-synchronized reset(Landroid/content/Context;Ljava/lang/String;)V
    .registers 6

    const-class v0, Lio/mesalabs/unica/settings/extra/MockLocationApps;

    monitor-enter v0

    .line 98
    :try_start_3
    const-class v1, Landroid/app/AppOpsManager;

    invoke-virtual {p0, v1}, Landroid/content/Context;->getSystemService(Ljava/lang/Class;)Ljava/lang/Object;

    move-result-object v1

    check-cast v1, Landroid/app/AppOpsManager;
    :try_end_b
    .catchall {:try_start_3 .. :try_end_b} :catchall_45

    .line 99
    if-nez v1, :cond_f

    monitor-exit v0

    return-void

    .line 101
    :cond_f
    :try_start_f
    invoke-virtual {p0}, Landroid/content/Context;->getPackageManager()Landroid/content/pm/PackageManager;

    move-result-object p0

    const/4 v2, 0x0

    invoke-virtual {p0, p1, v2}, Landroid/content/pm/PackageManager;->getApplicationInfo(Ljava/lang/String;I)Landroid/content/pm/ApplicationInfo;

    move-result-object p0

    iget p0, p0, Landroid/content/pm/ApplicationInfo;->uid:I

    .line 102
    const-string v2, "android:mock_location"

    invoke-virtual {v1, v2, p0, p1}, Landroid/app/AppOpsManager;->unsafeCheckOpNoThrow(Ljava/lang/String;ILjava/lang/String;)I

    move-result v2

    const/4 v3, 0x2

    if-eq v2, v3, :cond_42

    .line 103
    invoke-static {v1, p0, p1, v3}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->setMode(Landroid/app/AppOpsManager;ILjava/lang/String;I)V
    :try_end_26
    .catch Landroid/content/pm/PackageManager$NameNotFoundException; {:try_start_f .. :try_end_26} :catch_41
    .catch Ljava/lang/RuntimeException; {:try_start_f .. :try_end_26} :catch_27
    .catchall {:try_start_f .. :try_end_26} :catchall_45

    goto :goto_42

    .line 107
    :catch_27
    move-exception p0

    .line 108
    :try_start_28
    const-string v1, "UnicaMockLocation"

    new-instance v2, Ljava/lang/StringBuilder;

    invoke-direct {v2}, Ljava/lang/StringBuilder;-><init>()V

    const-string v3, "reset failed for "

    invoke-virtual {v2, v3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object v2

    invoke-virtual {v2, p1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p1

    invoke-virtual {p1}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object p1

    invoke-static {v1, p1, p0}, Landroid/util/Log;->w(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)I
    :try_end_40
    .catchall {:try_start_28 .. :try_end_40} :catchall_45

    goto :goto_43

    .line 105
    :catch_41
    move-exception p0

    .line 109
    :cond_42
    :goto_42
    nop

    .line 110
    :goto_43
    monitor-exit v0

    return-void

    .line 97
    :catchall_45
    move-exception p0

    :try_start_46
    monitor-exit v0
    :try_end_47
    .catchall {:try_start_46 .. :try_end_47} :catchall_45

    throw p0
.end method

.method static selected(Landroid/content/Context;)Ljava/lang/String;
    .registers 2

    .line 41
    invoke-virtual {p0}, Landroid/content/Context;->getContentResolver()Landroid/content/ContentResolver;

    move-result-object p0

    const-string v0, "unica_mock_location_app"

    invoke-static {p0, v0}, Landroid/provider/Settings$System;->getString(Landroid/content/ContentResolver;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p0

    .line 42
    if-nez p0, :cond_e

    const-string p0, ""

    :cond_e
    return-object p0
.end method

.method private static setMode(Landroid/app/AppOpsManager;ILjava/lang/String;I)V
    .registers 10

    .line 146
    const-string v0, "UnicaMockLocation"

    :try_start_2
    const-class v1, Landroid/app/AppOpsManager;

    const-string v2, "setMode"

    const/4 v3, 0x4

    new-array v3, v3, [Ljava/lang/Class;

    const-class v4, Ljava/lang/String;

    const/4 v5, 0x0

    aput-object v4, v3, v5

    sget-object v4, Ljava/lang/Integer;->TYPE:Ljava/lang/Class;

    const/4 v5, 0x1

    aput-object v4, v3, v5

    const-class v4, Ljava/lang/String;

    const/4 v5, 0x2

    aput-object v4, v3, v5

    sget-object v4, Ljava/lang/Integer;->TYPE:Ljava/lang/Class;

    const/4 v5, 0x3

    aput-object v4, v3, v5

    invoke-virtual {v1, v2, v3}, Ljava/lang/Class;->getMethod(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;

    move-result-object v1

    .line 148
    const-string v2, "android:mock_location"

    invoke-static {p1}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object p1

    invoke-static {p3}, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;

    move-result-object v3

    filled-new-array {v2, p1, p2, v3}, [Ljava/lang/Object;

    move-result-object p1

    invoke-virtual {v1, p0, p1}, Ljava/lang/reflect/Method;->invoke(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;

    .line 149
    new-instance p0, Ljava/lang/StringBuilder;

    invoke-direct {p0}, Ljava/lang/StringBuilder;-><init>()V

    const-string p1, "mock location "

    invoke-virtual {p0, p1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    if-nez p3, :cond_42

    const-string p1, "allowed"

    goto :goto_44

    :cond_42
    const-string p1, "reset"

    :goto_44
    invoke-virtual {p0, p1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    const-string p1, " for "

    invoke-virtual {p0, p1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    invoke-virtual {p0, p2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p0

    invoke-virtual {p0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object p0

    invoke-static {v0, p0}, Landroid/util/Log;->i(Ljava/lang/String;Ljava/lang/String;)I
    :try_end_59
    .catch Ljava/lang/Exception; {:try_start_2 .. :try_end_59} :catch_5a

    .line 153
    goto :goto_71

    .line 151
    :catch_5a
    move-exception p0

    .line 152
    new-instance p1, Ljava/lang/StringBuilder;

    invoke-direct {p1}, Ljava/lang/StringBuilder;-><init>()V

    const-string p3, "setMode failed for "

    invoke-virtual {p1, p3}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p1

    invoke-virtual {p1, p2}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    move-result-object p1

    invoke-virtual {p1}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object p1

    invoke-static {v0, p1, p0}, Landroid/util/Log;->w(Ljava/lang/String;Ljava/lang/String;Ljava/lang/Throwable;)I

    .line 154
    :goto_71
    return-void
.end method

.method static setSelected(Landroid/content/Context;Ljava/lang/String;)V
    .registers 3

    .line 46
    invoke-virtual {p0}, Landroid/content/Context;->getContentResolver()Landroid/content/ContentResolver;

    move-result-object p0

    .line 47
    if-nez p1, :cond_8

    const-string p1, ""

    :cond_8
    const-string v0, "unica_mock_location_app"

    invoke-static {p0, v0, p1}, Landroid/provider/Settings$System;->putString(Landroid/content/ContentResolver;Ljava/lang/String;Ljava/lang/String;)Z

    .line 48
    return-void
.end method
