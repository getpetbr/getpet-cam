// Configuração do painel GetPet Cam.
// 1) Cole aqui os dados do Firebase (Configurações do projeto › Seus apps › app Web › Config).
// 2) Salve e arraste a pasta "painel" para o Netlify.
// Se deixar em branco, o painel pede esses dados na primeira vez que abrir (em cada computador).
window.GETPET = {
  firebase: {
    apiKey: "",
    authDomain: "",
    projectId: "",
    storageBucket: "",
    messagingSenderId: "",
    appId: ""
  },
  // Final dos logins criados para os motoristas (não precisa ser um e-mail real)
  dominioLogin: "getpet.com.br",
  // Link para o motorista baixar o app (ex.: link do APK no Google Drive). Vai na mensagem de acesso.
  linkApp: "https://drive.google.com/file/d/1hv5BFrImq6j2fLGZoCsRRYfzCALjLlsQ/view?usp=sharing"
};
