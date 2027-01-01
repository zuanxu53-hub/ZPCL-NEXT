import {format} from "./format.js"

export function activate(api) {
  api.registerCommand("inspect", ctx => {
    const stats = ctx.services.read("dev.zpcl.journal")
    ctx.ui.render([{type:"heading",label:"来自游玩手账"}, {type:"text",label:format(stats)}])
  })
}