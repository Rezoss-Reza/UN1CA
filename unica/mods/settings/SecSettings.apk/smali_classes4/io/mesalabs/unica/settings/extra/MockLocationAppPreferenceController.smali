.class public Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;
.super Lcom/android/settings/core/BasePreferenceController;
.source "MockLocationAppPreferenceController.java"

# interfaces
.implements Landroidx/preference/Preference$OnPreferenceChangeListener;


# instance fields
.field private mPreference:Landroidx/preference/ListPreference;


# direct methods
.method public constructor <init>(Landroid/content/Context;Ljava/lang/String;)V
    .registers 3

    .line 29
    invoke-direct {p0, p1, p2}, Lcom/android/settings/core/BasePreferenceController;-><init>(Landroid/content/Context;Ljava/lang/String;)V

    .line 30
    return-void
.end method

.method private populate()V
    .registers 12

    .line 55
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-virtual {v0}, Landroid/content/Context;->getPackageManager()Landroid/content/pm/PackageManager;

    move-result-object v0

    .line 56
    iget-object v1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-static {v1}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->selected(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v1

    .line 58
    new-instance v2, Ljava/util/ArrayList;

    invoke-direct {v2}, Ljava/util/ArrayList;-><init>()V

    .line 59
    iget-object v3, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-static {v3}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->candidates(Landroid/content/Context;)Ljava/util/List;

    move-result-object v3

    invoke-interface {v3}, Ljava/util/List;->iterator()Ljava/util/Iterator;

    move-result-object v3

    :goto_1b
    invoke-interface {v3}, Ljava/util/Iterator;->hasNext()Z

    move-result v4

    if-eqz v4, :cond_40

    invoke-interface {v3}, Ljava/util/Iterator;->next()Ljava/lang/Object;

    move-result-object v4

    check-cast v4, Landroid/content/pm/PackageInfo;

    .line 60
    iget-object v5, v4, Landroid/content/pm/PackageInfo;->applicationInfo:Landroid/content/pm/ApplicationInfo;

    invoke-virtual {v5, v0}, Landroid/content/pm/ApplicationInfo;->loadLabel(Landroid/content/pm/PackageManager;)Ljava/lang/CharSequence;

    move-result-object v5

    .line 61
    if-nez v5, :cond_32

    iget-object v5, v4, Landroid/content/pm/PackageInfo;->packageName:Ljava/lang/String;

    goto :goto_36

    :cond_32
    invoke-interface {v5}, Ljava/lang/CharSequence;->toString()Ljava/lang/String;

    move-result-object v5

    :goto_36
    iget-object v4, v4, Landroid/content/pm/PackageInfo;->packageName:Ljava/lang/String;

    filled-new-array {v5, v4}, [Ljava/lang/String;

    move-result-object v4

    invoke-interface {v2, v4}, Ljava/util/List;->add(Ljava/lang/Object;)Z

    .line 62
    goto :goto_1b

    .line 63
    :cond_40
    new-instance v0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController$1;

    invoke-direct {v0, p0}, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController$1;-><init>(Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;)V

    invoke-static {v2, v0}, Ljava/util/Collections;->sort(Ljava/util/List;Ljava/util/Comparator;)V

    .line 70
    invoke-virtual {v1}, Ljava/lang/String;->isEmpty()Z

    move-result v0

    .line 71
    invoke-interface {v2}, Ljava/util/List;->size()I

    move-result v3

    const/4 v4, 0x1

    add-int/2addr v3, v4

    new-array v3, v3, [Ljava/lang/CharSequence;

    .line 72
    invoke-interface {v2}, Ljava/util/List;->size()I

    move-result v5

    add-int/2addr v5, v4

    new-array v5, v5, [Ljava/lang/CharSequence;

    .line 73
    const-string v6, "unica_mock_location_app_none"

    const-string v7, "None"

    invoke-direct {p0, v6, v7}, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->string(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object v6

    const/4 v7, 0x0

    aput-object v6, v3, v7

    .line 74
    const-string v6, ""

    aput-object v6, v5, v7

    .line 75
    move v8, v7

    :goto_6b
    invoke-interface {v2}, Ljava/util/List;->size()I

    move-result v9

    if-ge v8, v9, :cond_98

    .line 76
    add-int/lit8 v9, v8, 0x1

    invoke-interface {v2, v8}, Ljava/util/List;->get(I)Ljava/lang/Object;

    move-result-object v10

    check-cast v10, [Ljava/lang/String;

    aget-object v10, v10, v7

    aput-object v10, v3, v9

    .line 77
    invoke-interface {v2, v8}, Ljava/util/List;->get(I)Ljava/lang/Object;

    move-result-object v10

    check-cast v10, [Ljava/lang/String;

    aget-object v10, v10, v4

    aput-object v10, v5, v9

    .line 78
    invoke-interface {v2, v8}, Ljava/util/List;->get(I)Ljava/lang/Object;

    move-result-object v8

    check-cast v8, [Ljava/lang/String;

    aget-object v8, v8, v4

    invoke-virtual {v8, v1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result v8

    if-eqz v8, :cond_96

    move v0, v4

    .line 75
    :cond_96
    move v8, v9

    goto :goto_6b

    .line 80
    :cond_98
    if-nez v0, :cond_9b

    move-object v1, v6

    .line 82
    :cond_9b
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mPreference:Landroidx/preference/ListPreference;

    invoke-virtual {v0, v3}, Landroidx/preference/ListPreference;->setEntries([Ljava/lang/CharSequence;)V

    .line 83
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mPreference:Landroidx/preference/ListPreference;

    iput-object v5, v0, Landroidx/preference/ListPreference;->mEntryValues:[Ljava/lang/CharSequence;

    .line 84
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mPreference:Landroidx/preference/ListPreference;

    invoke-virtual {v0, v1}, Landroidx/preference/ListPreference;->setValue(Ljava/lang/String;)V

    .line 85
    return-void
.end method

.method private string(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
    .registers 6

    .line 88
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-virtual {v0}, Landroid/content/Context;->getResources()Landroid/content/res/Resources;

    move-result-object v0

    iget-object v1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-virtual {v1}, Landroid/content/Context;->getPackageName()Ljava/lang/String;

    move-result-object v1

    const-string v2, "string"

    invoke-virtual {v0, p1, v2, v1}, Landroid/content/res/Resources;->getIdentifier(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)I

    move-result p1

    .line 89
    if-eqz p1, :cond_1a

    iget-object p2, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-virtual {p2, p1}, Landroid/content/Context;->getString(I)Ljava/lang/String;

    move-result-object p2

    :cond_1a
    return-object p2
.end method


# virtual methods
.method public displayPreference(Landroidx/preference/PreferenceScreen;)V
    .registers 3

    .line 39
    invoke-super {p0, p1}, Lcom/android/settings/core/BasePreferenceController;->displayPreference(Landroidx/preference/PreferenceScreen;)V

    .line 40
    invoke-virtual {p0}, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->getPreferenceKey()Ljava/lang/String;

    move-result-object v0

    invoke-virtual {p1, v0}, Landroidx/preference/PreferenceScreen;->findPreference(Ljava/lang/CharSequence;)Landroidx/preference/Preference;

    move-result-object p1

    .line 41
    instance-of v0, p1, Landroidx/preference/ListPreference;

    if-nez v0, :cond_10

    return-void

    .line 42
    :cond_10
    check-cast p1, Landroidx/preference/ListPreference;

    iput-object p1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mPreference:Landroidx/preference/ListPreference;

    .line 43
    invoke-direct {p0}, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->populate()V

    .line 44
    iget-object p1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mPreference:Landroidx/preference/ListPreference;

    invoke-virtual {p1, p0}, Landroidx/preference/ListPreference;->setOnPreferenceChangeListener(Landroidx/preference/Preference$OnPreferenceChangeListener;)V

    .line 45
    return-void
.end method

.method public getAvailabilityStatus()I
    .registers 2

    .line 34
    const/4 v0, 0x0

    return v0
.end method

.method public getLaunchIntent()Landroid/content/Intent;
    .registers 2

    .line 103
    const/4 v0, 0x0

    return-object v0
.end method

.method public getSliceHighlightMenuRes()I
    .registers 2

    .line 133
    const/4 v0, 0x0

    return v0
.end method

.method public getStatusText()Ljava/lang/String;
    .registers 2

    .line 108
    const/4 v0, 0x0

    return-object v0
.end method

.method public getValue()Lcom/samsung/android/settings/cube/ControlValue;
    .registers 2

    .line 113
    const/4 v0, 0x0

    return-object v0
.end method

.method public isControllable()Z
    .registers 2

    .line 118
    const/4 v0, 0x0

    return v0
.end method

.method public needUserInteraction(Ljava/lang/Object;)Lcom/samsung/android/settings/cube/Controllable$ControllableType;
    .registers 2

    .line 123
    sget-object p1, Lcom/samsung/android/settings/cube/Controllable$ControllableType;->NO_INTERACTION:Lcom/samsung/android/settings/cube/Controllable$ControllableType;

    return-object p1
.end method

.method public onPreferenceChange(Landroidx/preference/Preference;Ljava/lang/Object;)Z
    .registers 5

    .line 94
    const-string p1, ""

    if-nez p2, :cond_6

    move-object p2, p1

    goto :goto_a

    :cond_6
    invoke-virtual {p2}, Ljava/lang/Object;->toString()Ljava/lang/String;

    move-result-object p2

    .line 95
    :goto_a
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-static {v0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->selected(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v0

    .line 96
    iget-object v1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-static {v1, p2}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->setSelected(Landroid/content/Context;Ljava/lang/String;)V

    .line 97
    iget-object v1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-virtual {v0, p2}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result p2

    if-eqz p2, :cond_1e

    goto :goto_1f

    :cond_1e
    move-object p1, v0

    :goto_1f
    invoke-static {v1, p1}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->applyAsync(Landroid/content/Context;Ljava/lang/String;)V

    .line 98
    const/4 p1, 0x1

    return p1
.end method

.method public runDefaultAction()Z
    .registers 2

    .line 128
    const/4 v0, 0x0

    return v0
.end method

.method public updateState(Landroidx/preference/Preference;)V
    .registers 3

    .line 49
    invoke-super {p0, p1}, Lcom/android/settings/core/BasePreferenceController;->updateState(Landroidx/preference/Preference;)V

    .line 51
    iget-object p1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mPreference:Landroidx/preference/ListPreference;

    if-eqz p1, :cond_12

    iget-object p1, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mPreference:Landroidx/preference/ListPreference;

    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationAppPreferenceController;->mContext:Landroid/content/Context;

    invoke-static {v0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->selected(Landroid/content/Context;)Ljava/lang/String;

    move-result-object v0

    invoke-virtual {p1, v0}, Landroidx/preference/ListPreference;->setValue(Ljava/lang/String;)V

    .line 52
    :cond_12
    return-void
.end method
