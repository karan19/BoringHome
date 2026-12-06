from django import forms
from .models import Device

class ProtectedAppForm(forms.Form):
    device = forms.ModelChoiceField(queryset=Device.objects.none())
    label = forms.CharField(label="App name", max_length=100, strip=True)
    package = forms.RegexField(label="Android package", max_length=240,
        regex=r"\A[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+\Z",
        help_text="Use the package from the app’s Play Store listing.")

    def __init__(self, manager, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.fields["device"].queryset = Device.objects.filter(manager=manager)
        self.fields["device"].label_from_instance = lambda device: device.label

    def clean_package(self):
        package = self.cleaned_data["package"]
        if package in {"app.boring.olauncher", "app.boring.olauncher.debug", "com.whatsapp", "com.nexusnote.mobile"}:
            raise forms.ValidationError("Choose an app outside the launcher and essential apps.")
        return package
