.class public Lio/mesalabs/unica/settings/extra/MockLocationPreferenceController;
.super Lcom/android/settings/core/TogglePreferenceController;
.source "MockLocationPreferenceController.java"


# direct methods
.method public constructor <init>(Landroid/content/Context;Ljava/lang/String;)V
    .registers 3

    .line 20
    invoke-direct {p0, p1, p2}, Lcom/android/settings/core/TogglePreferenceController;-><init>(Landroid/content/Context;Ljava/lang/String;)V

    .line 21
    return-void
.end method


# virtual methods
.method public getAvailabilityStatus()I
    .registers 2

    .line 25
    const/4 v0, 0x0

    return v0
.end method

.method public getLaunchIntent()Landroid/content/Intent;
    .registers 2

    .line 48
    const/4 v0, 0x0

    return-object v0
.end method

.method public getStatusText()Ljava/lang/String;
    .registers 2

    .line 53
    const/4 v0, 0x0

    return-object v0
.end method

.method public isChecked()Z
    .registers 2

    .line 30
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationPreferenceController;->mContext:Landroid/content/Context;

    invoke-static {v0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->isEnabled(Landroid/content/Context;)Z

    move-result v0

    return v0
.end method

.method public isControllable()Z
    .registers 2

    .line 43
    const/4 v0, 0x1

    return v0
.end method

.method public needUserInteraction(Ljava/lang/Object;)Lcom/samsung/android/settings/cube/Controllable$ControllableType;
    .registers 2

    .line 58
    sget-object p1, Lcom/samsung/android/settings/cube/Controllable$ControllableType;->NO_INTERACTION:Lcom/samsung/android/settings/cube/Controllable$ControllableType;

    return-object p1
.end method

.method public runDefaultAction()Z
    .registers 2

    .line 63
    const/4 v0, 0x0

    return v0
.end method

.method public setChecked(Z)Z
    .registers 4

    .line 35
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationPreferenceController;->mContext:Landroid/content/Context;

    invoke-virtual {v0}, Landroid/content/Context;->getContentResolver()Landroid/content/ContentResolver;

    move-result-object v0

    .line 36
    nop

    .line 35
    const-string v1, "unica_mock_location"

    invoke-static {v0, v1, p1}, Landroid/provider/Settings$System;->putInt(Landroid/content/ContentResolver;Ljava/lang/String;I)Z

    move-result p1

    .line 37
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationPreferenceController;->mContext:Landroid/content/Context;

    invoke-static {v0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->applyAsync(Landroid/content/Context;)V

    .line 38
    return p1
.end method
