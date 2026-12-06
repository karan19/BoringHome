import hashlib
import json
import uuid
from datetime import timedelta
from django.contrib.auth.decorators import login_required
from django.db import transaction
from django.http import JsonResponse, HttpResponseBadRequest
from django.shortcuts import get_object_or_404, redirect, render
from django.utils import timezone
from django.views.decorators.csrf import csrf_exempt
from django.views.decorators.http import require_GET, require_POST
from .models import AccessRequest, AppRule, Device, ManagerNotification

def device_for(request):
    scheme, _, token = request.headers.get("Authorization", "").partition(" ")
    if scheme != "Bearer" or not 32 <= len(token) <= 128:
        return None
    digest = hashlib.sha256(token.encode()).hexdigest()
    return Device.objects.filter(token_digest=digest, manager__is_active=True).first()

def denied():
    return JsonResponse({"error": "Device authentication required"}, status=401)

def status_of(item, now):
    if item.expires and now >= item.expires:
        return "expired"
    if item.status == "approved" and not item.activated and now >= item.decided + timedelta(hours=1):
        return "expired"
    return item.status

def receipt(item, now):
    return {"id": str(item.id), "package": item.rule.package, "status": status_of(item, now),
            "remaining_seconds": max(0, int((item.expires - now).total_seconds())) if item.expires else 0}

@login_required
@require_GET
def inbox(request):
    items = AccessRequest.objects.filter(rule__device__manager=request.user).select_related("rule__device")
    now = timezone.now()
    rows = [(item, status_of(item, now)) for item in items.order_by("-requested")[:100]]
    return render(request, "inbox.html", {"rows": rows})

@login_required
@require_POST
def decide(request, pk):
    decision = request.POST.get("decision")
    if decision not in ("approved", "denied"):
        return HttpResponseBadRequest()
    with transaction.atomic():
        item = get_object_or_404(AccessRequest, pk=pk, rule__device__manager=request.user)
        AccessRequest.objects.filter(pk=item.pk, status="pending").update(status=decision, decided=timezone.now())
    return redirect("/")

@require_GET
def rules(request):
    device = device_for(request)
    if not device:
        return denied()
    return JsonResponse({"apps": list(AppRule.objects.filter(device=device).values("package", "label"))})

@csrf_exempt
@require_POST
def submit(request):
    device = device_for(request)
    if not device:
        return denied()
    try:
        data = json.loads(request.body)
        client_id = uuid.UUID(data["client_id"])
        reason = data["reason"].strip()
        package = data["package"]
        urgent = data.get("urgent", False)
        if not 1 <= len(reason) <= 500 or type(urgent) is not bool or not isinstance(package, str):
            raise ValueError
    except (TypeError, ValueError, KeyError, AttributeError):
        return JsonResponse({"error": "Invalid request"}, status=400)
    rule = get_object_or_404(AppRule, device=device, package=package)
    with transaction.atomic():
        item, created = AccessRequest.objects.get_or_create(rule=rule, client_id=client_id,
            defaults={"reason": reason, "urgent": urgent})
        if created:
            ManagerNotification.objects.create(request=item)
    return JsonResponse(receipt(item, timezone.now()), status=201 if created else 200)

@require_GET
def detail(request, pk):
    device = device_for(request)
    if not device:
        return denied()
    item = get_object_or_404(AccessRequest, pk=pk, rule__device=device)
    return JsonResponse(receipt(item, timezone.now()))

@csrf_exempt
@require_POST
def activate(request, pk):
    device = device_for(request)
    if not device:
        return denied()
    with transaction.atomic():
        item = get_object_or_404(AccessRequest, pk=pk, rule__device=device)
        now = timezone.now()
        if status_of(item, now) == "approved" and item.activated is None:
            item.activated = now
            item.expires = now + timedelta(minutes=15)
            item.save(update_fields=["activated", "expires"])
        return JsonResponse(receipt(item, now))

@login_required
def manage_rules(request):
    from .forms import ProtectedAppForm
    form = ProtectedAppForm(request.user, request.POST if request.method == "POST" else None)
    if request.method == "POST" and form.is_valid():
        values = form.cleaned_data
        AppRule.objects.update_or_create(device=values["device"], package=values["package"],
                                         defaults={"label": values["label"]})
        return redirect("/apps/")
    items = AppRule.objects.filter(device__manager=request.user).select_related("device").order_by("device__label", "label")
    return render(request, "apps.html", {"form": form, "items": items})


@csrf_exempt
@require_POST
def report_policy(request):
    device = device_for(request)
    if not device:
        return denied()
    states = {"install_blocked", "use_blocked", "install_unsupported", "protected_app", "temporary_access", "failed"}
    try:
        reports = json.loads(request.body)["reports"]
        if not isinstance(reports, dict) or len(reports) > 100 or any(
                not isinstance(pkg, str) or state not in states for pkg, state in reports.items()):
            raise ValueError
    except (ValueError, KeyError, TypeError):
        return JsonResponse({"error": "Invalid report"}, status=400)
    with transaction.atomic():
        now = timezone.now()
        for pkg, state in reports.items():
            AppRule.objects.filter(device=device, package=pkg).update(device_status=state, reported_at=now)
    return JsonResponse({"received": True})
