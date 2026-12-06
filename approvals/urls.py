from django.contrib.auth.views import LoginView, LogoutView
from django.urls import path
from inbox import views

urlpatterns = [
    path("apps/", views.manage_rules),
    path("", views.inbox), path("login/", LoginView.as_view()), path("logout/", LogoutView.as_view()),
    path("requests/<uuid:pk>/decision/", views.decide),
    path("device/policy-report/", views.report_policy),
    path("device/rules/", views.rules), path("device/requests/", views.submit),
    path("device/requests/<uuid:pk>/", views.detail), path("device/requests/<uuid:pk>/activate/", views.activate),
]
