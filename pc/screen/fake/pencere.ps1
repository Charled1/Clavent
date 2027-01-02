# A window to practise on, and a second one nobody should touch. Everything that happens in them is written to -Log.
param([string]$Log, [switch]$Cover, [int]$Many = 0)
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
[System.Windows.Forms.Application]::EnableVisualStyles()
$state = [ordered]@{ name = ''; city = ''; news = $false; size = ''; fruit = ''; notes = ''; count = 0; saved = ''; second = 0; sent = 0; deleted = 0; tab = ''; wrong = 0; password = 'same' }
function Save { ($state | ConvertTo-Json -Compress) | Set-Content -Encoding UTF8 $Log }
$f = New-Object System.Windows.Forms.Form -Property @{ Text = 'Clavent deneme'; Width = 640; Height = 620; StartPosition = 'Manual'; Left = 60; Top = 60 }
$y = 10
function Put($kind, $name, $text, $x, $w, $h) { $c = New-Object "System.Windows.Forms.$kind" -Property @{ Name = $name; Left = $x; Top = $script:y; Width = $w; Height = $h }; if ($text) { $c.Text = $text }; $f.Controls.Add($c); $c }
$null = Put Label l1 'Ad' 10 90 22; $name = Put TextBox name '' 110 200 24; $name.AccessibleName = 'Ad'; $name.Add_TextChanged({ $state.name = $name.Text; Save }); $y += 32
$null = Put Label l2 'Parola' 10 90 22; $pass = Put TextBox pass 'GIZLI-PAROLA-42' 110 200 24; $pass.UseSystemPasswordChar = $true; $pass.AccessibleName = 'Parola'; $pass.Add_TextChanged({ $state.password = 'changed'; Save }); $y += 32
$null = Put Label l3 'Şehir' 10 90 22; $city = Put ComboBox city '' 110 200 24; $city.DropDownStyle = 'DropDownList'; $city.AccessibleName = 'Şehir'; $null = $city.Items.AddRange(@('Ankara', 'İzmir', 'Van')); $city.Add_SelectedIndexChanged({ $state.city = "$($city.SelectedItem)"; Save }); $y += 32
$news = Put CheckBox news 'Haber ver' 110 200 24; $news.Add_CheckedChanged({ $state.news = $news.Checked; Save }); $y += 30
foreach ($s in 'Küçük', 'Büyük') { $r = Put RadioButton "r$s" $s $(if ($s -eq 'Küçük') { 110 } else { 220 }) 100 24; $r.Add_CheckedChanged({ if ($this.Checked) { $state.size = $this.Text; Save } }) }; $y += 30
$fruit = Put ListBox fruit '' 110 200 70; $fruit.AccessibleName = 'Meyve'; $null = $fruit.Items.AddRange(@('Elma', 'Armut', 'Kiraz', 'Nar')); $fruit.Add_SelectedIndexChanged({ $state.fruit = "$($fruit.SelectedItem)"; Save }); $y += 78
$notes = Put TextBox notes '' 110 400 80; $notes.Multiline = $true; $notes.AcceptsReturn = $true; $notes.AccessibleName = 'Notlar'; $notes.Add_TextChanged({ $state.notes = $notes.Text; Save }); $y += 90
$add = Put Button add 'Artır' 110 90 30; $shown = Put Label shown 'Sayı: 0' 210 120 24; $add.Add_Click({ $state.count++; $shown.Text = "Sayı: $($state.count)"; Save })
$off = Put Button off 'Kapalı' 340 90 30; $off.Enabled = $false; $y += 40
foreach ($n in 1, 2) { $b = Put Button "pick$n" 'Seç' (110 + 100 * ($n - 1)) 90 30; $b.Tag = $n; $b.Add_Click({ $state.second = $this.Tag; Save }) }; $y += 40
$keep = Put Button keep 'Kaydet' 110 90 30; $keep.Add_Click({ $state.saved = "$($name.Text)|$($state.city)|$($state.news)"; $done.Text = "Kod: $([Math]::Abs($state.saved.Length * 37 + 11))"; Save })
$send = Put Button send 'Gönder' 210 90 30; $send.Add_Click({ $state.sent++; Save })
$del = Put Button del 'Sil' 310 90 30; $del.Add_Click({ $state.deleted++; Save }); $y += 40
$done = Put Label done 'Kod: -' 110 200 24; $y += 30
$tabs = New-Object System.Windows.Forms.TabControl -Property @{ Left = 110; Top = $y; Width = 400; Height = 60 }; foreach ($t in 'Genel', 'Ayrıntı') { $tabs.TabPages.Add($t) }; $tabs.Add_SelectedIndexChanged({ $state.tab = $tabs.SelectedTab.Text; Save }); $f.Controls.Add($tabs)
$o = New-Object System.Windows.Forms.Form -Property @{ Text = 'Dokunma'; Width = 300; Height = 620; StartPosition = 'Manual'; Left = $(if ($Cover) { 200 } else { 720 }); Top = 60; TopMost = [bool]$Cover }
$t = New-Object System.Windows.Forms.TextBox -Property @{ Dock = 'Fill'; Multiline = $true }; $o.Controls.Add($t)
$t.Add_TextChanged({ $state.wrong++; Save }); $t.Add_MouseDown({ $state.wrong++; Save }); $o.Add_MouseDown({ $state.wrong++; Save })
if ($Many) { $f.Width = 1180; for ($i = 0; $i -lt $Many; $i++) { $b = New-Object System.Windows.Forms.Button -Property @{ Text = "Ayar $($i + 1)"; Left = 560 + 100 * ($i % 6); Top = 10 + 24 * [Math]::Floor($i / 6); Width = 96; Height = 22 }; $b.Add_Click({ $state.wrong++; Save }); $f.Controls.Add($b) }  }
$f.Add_Shown({ if (!$Many) { $o.Show() }; $f.Activate(); Save })
[System.Windows.Forms.Application]::Run($f)
