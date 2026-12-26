import SwiftUI

// The parts that show a plan (AppModel.strategy). No screen uses them at the moment.

extension Strategy {
    /// The numbered arrows of the plan, for BoardView.
    func arrows(for reader: Side) -> [RouteArrow] {
        ideas.enumerated().map { RouteArrow(route: $1.route, number: $0 + 1, color: side == reader ? .plan : .threat) }
    }
}

/// Under the board: what the arrows are for. Without `theirs`, there is nothing to switch to.
struct StrategyPanel: View {
    let own: Strategy
    let theirs: Strategy?
    let position: Position
    @Binding var showsTheirs: Bool

    var body: some View {
        let shown = showsTheirs ? theirs ?? own : own
        VStack(alignment: .leading, spacing: 8) {
            if theirs != nil {
                Picker("Plan", selection: $showsTheirs) {
                    Text("Your plan").tag(false)
                    Text("Their plan").tag(true)
                }
                .pickerStyle(.segmented)
            }
            Text(shown.title(opponent: position.king(shown.side.other) ?? 0)).font(.headline)
            Text(shown.text(in: position, reader: own.side)).foregroundStyle(.secondary)
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.horizontal)
    }
}
