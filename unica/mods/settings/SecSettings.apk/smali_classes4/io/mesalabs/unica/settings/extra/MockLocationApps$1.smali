.class Lio/mesalabs/unica/settings/extra/MockLocationApps$1;
.super Ljava/lang/Object;
.source "MockLocationApps.java"

# interfaces
.implements Ljava/lang/Runnable;


# annotations
.annotation system Ldalvik/annotation/EnclosingMethod;
    value = Lio/mesalabs/unica/settings/extra/MockLocationApps;->applyAsync(Landroid/content/Context;Ljava/lang/String;)V
.end annotation

.annotation system Ldalvik/annotation/InnerClass;
    accessFlags = 0x0
    name = null
.end annotation


# instance fields
.field final synthetic val$app:Landroid/content/Context;

.field final synthetic val$previousPick:Ljava/lang/String;


# direct methods
.method constructor <init>(Ljava/lang/String;Landroid/content/Context;)V
    .registers 3
    .annotation system Ldalvik/annotation/Signature;
        value = {
            "()V"
        }
    .end annotation

    .line 86
    iput-object p1, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$previousPick:Ljava/lang/String;

    iput-object p2, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$app:Landroid/content/Context;

    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    return-void
.end method


# virtual methods
.method public run()V
    .registers 3

    .line 89
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$previousPick:Ljava/lang/String;

    if-eqz v0, :cond_1b

    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$previousPick:Ljava/lang/String;

    invoke-virtual {v0}, Ljava/lang/String;->isEmpty()Z

    move-result v0

    if-nez v0, :cond_1b

    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$app:Landroid/content/Context;

    invoke-static {v0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->isEnabled(Landroid/content/Context;)Z

    move-result v0

    if-eqz v0, :cond_1b

    .line 90
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$app:Landroid/content/Context;

    iget-object v1, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$previousPick:Ljava/lang/String;

    invoke-static {v0, v1}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->reset(Landroid/content/Context;Ljava/lang/String;)V

    .line 92
    :cond_1b
    iget-object v0, p0, Lio/mesalabs/unica/settings/extra/MockLocationApps$1;->val$app:Landroid/content/Context;

    invoke-static {v0}, Lio/mesalabs/unica/settings/extra/MockLocationApps;->apply(Landroid/content/Context;)V

    .line 93
    return-void
.end method
